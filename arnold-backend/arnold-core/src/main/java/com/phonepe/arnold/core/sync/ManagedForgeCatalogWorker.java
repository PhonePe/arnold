/*
 * Copyright (c) 2026 Original Author(s), PhonePe Limited
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.phonepe.arnold.core.sync;

import com.aerospike.client.query.PartitionFilter;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.cluster.ClusterNodeIdentity;
import com.phonepe.arnold.core.model.cluster.ClusterControlRecord;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.UserChangeRequest;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.services.LeaderElectionService;
import com.phonepe.arnold.core.services.impl.ForgeCatalogService;
import com.phonepe.arnold.core.storage.ClusterControlStore;
import com.phonepe.arnold.core.storage.UserChangeRequestStore;
import com.phonepe.arnold.core.storage.aerospike.AerospikeChangeRequestStore;
import io.dropwizard.lifecycle.Managed;
import lombok.extern.slf4j.Slf4j;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
@Singleton
public class ManagedForgeCatalogWorker implements Managed {
    static final String BACKFILL = "forge-catalog-backfill-v1";
    static final String CHECKPOINT = "migration:" + BACKFILL;
    static final String ENRICH = "forge-catalog-enrichment";
    private static final int PARTITIONS = PartitionFilter.all().getCount();
    private static final int RANGE = 32;
    private static final long SCAN_LEASE_MS = TimeUnit.MINUTES.toMillis(2);
    private static final int PENDING_PAGE_SIZE = 100;
    private static final int MAX_PENDING_PAGES = 20;
    private static final long PENDING_BUDGET = TimeUnit.SECONDS.toNanos(2);

    private final boolean backfillEnabled;
    private final boolean useAssociatedUser;
    private final AerospikeChangeRequestStore changes;
    private final UserChangeRequestStore associations;
    private final ClusterControlStore control;
    private final LeaderElectionService election;
    private final ForgeCatalogService catalog;
    private final String node;
    private ScheduledExecutorService executor;
    private boolean complete;
    private long scanLeaseUntil;
    private PartitionFilter pendingCursor = PartitionFilter.all();

    @Inject
    public ManagedForgeCatalogWorker(final ArnoldCoreConfiguration config, final AerospikeChangeRequestStore changes,
                                     final UserChangeRequestStore associations, final ClusterControlStore control,
                                     final LeaderElectionService election, final ForgeCatalogService catalog,
                                     final ClusterNodeIdentity identity) {
        this.backfillEnabled = config.isForgeCatalogBackfillEnabled();
        final var gitLab = config.getGitlabConfiguration();
        this.useAssociatedUser = gitLab == null || gitLab.serviceToken() == null || gitLab.serviceToken().isBlank();
        this.changes = changes;
        this.associations = associations;
        this.control = control;
        this.election = election;
        this.catalog = catalog;
        this.node = identity.id();
    }

    @Override
    public void start() {
        executor = Executors.newScheduledThreadPool(backfillEnabled ? 2 : 1, runnable -> {
            final var thread = new Thread(runnable, "arnold-forge-catalog");
            thread.setDaemon(true);
            return thread;
        });
        schedule(ENRICH, this::enrich, 30);
        if (backfillEnabled) {
            schedule(BACKFILL, this::backfill, 10);
        }
    }

    private void schedule(final String name, final Runnable task, final int seconds) {
        executor.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("{} failed; will retry", name, e);
            }
        }, seconds, seconds, TimeUnit.SECONDS);
    }

    void enrich() {
        if (election.acquireOrRenew(ENRICH, node, TimeUnit.MINUTES.toMillis(10)).leader()) {
            try {
                final long started = System.nanoTime();
                for (int page = 0; page < MAX_PENDING_PAGES; page++) {
                    if (changes.processCatalogPending(PENDING_PAGE_SIZE, pendingCursor, this::observe)) {
                        pendingCursor = PartitionFilter.all();
                        break;
                    }
                    if (System.nanoTime() - started >= PENDING_BUDGET || Thread.currentThread().isInterrupted()) {
                        break;
                    }
                }
            } finally {
                catalog.enrichPending();
            }
        }
    }

    void backfill() {
        if (!backfillEnabled || complete) {
            return;
        }
        final var previous = control.getVersioned(CHECKPOINT);
        final int first = previous.map(row -> Integer.parseInt(row.value().value())).orElse(0);
        if (first == PARTITIONS) {
            complete = true;
            return;
        }
        if (!takeScanLease()) {
            return;
        }
        final var count = Math.min(RANGE, PARTITIONS - first);
        changes.scanPartitions(first, count, change -> {
            checkScanLease();
            observe(change);
        });
        checkScanLease();
        final int next = first + count;
        final var checkpoint = new ClusterControlRecord(CHECKPOINT, "MIGRATION", Integer.toString(next), node, 0,
                System.currentTimeMillis());
        // CAS fences late finishers: replay is safe, but an older range must not move the cursor backwards.
        if (previous.isEmpty()) {
            control.create(checkpoint);
        } else {
            control.update(checkpoint, previous.get().version());
        }
        complete = next == PARTITIONS;
        if (complete) {
            log.info("{} local scan complete; remote catalog enrichment continues independently", BACKFILL);
        }
    }

    private void observe(final ChangeRequestRecord change) {
        if (change.catalogUserIds().isEmpty() && useAssociatedUser && change.provider() == VersionControlProviderType.GITLAB) {
            final var users = associations.findByMergeRequest(change.id()).stream().map(UserChangeRequest::userId)
                    .filter(id -> id != null && !id.isBlank()).distinct().toList();
            if (!users.isEmpty()) {
                catalog.observeWithUsers(change, users);
                return;
            }
        }
        catalog.observe(change);
    }

    private boolean takeScanLease() {
        final var lease = election.acquireOrRenew(BACKFILL, node, SCAN_LEASE_MS);
        scanLeaseUntil = lease.leaseUntil();
        return lease.leader();
    }

    private void checkScanLease() {
        if (Thread.currentThread().isInterrupted()
                || (System.currentTimeMillis() >= scanLeaseUntil - SCAN_LEASE_MS / 2 && !takeScanLease())) {
            throw new IllegalStateException("Forge catalog scan interrupted or lease lost");
        }
    }

    @Override
    public void stop() throws InterruptedException {
        if (executor != null) {
            executor.shutdownNow();
            if (executor.awaitTermination(5, TimeUnit.SECONDS)) {
                election.release(ENRICH, node);
                if (backfillEnabled) {
                    election.release(BACKFILL, node);
                }
            }
        }
    }
}
