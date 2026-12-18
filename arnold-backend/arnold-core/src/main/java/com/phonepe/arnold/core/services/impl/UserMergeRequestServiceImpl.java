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

package com.phonepe.arnold.core.services.impl;

import com.livetheoogway.crudstore.core.ConcurrentUpdateException;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.review.ArnoldReview;
import com.phonepe.arnold.core.model.sync.SyncStatus;
import com.phonepe.arnold.core.model.sync.UserSyncState;
import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.MergeRequestRole;
import com.phonepe.arnold.core.model.vcs.UserChangeRequest;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.services.ChangeRequestService;
import com.phonepe.arnold.core.services.UserMergeRequestService;
import com.phonepe.arnold.core.storage.ReviewStateStore;
import com.phonepe.arnold.core.storage.UserChangeRequestStore;
import com.phonepe.arnold.core.storage.UserSyncStateStore;
import com.phonepe.arnold.models.mergerequest.UserMergeRequestPageResponse;
import com.phonepe.arnold.models.mergerequest.UserMergeRequestResponse;
import com.phonepe.arnold.models.sync.UserSyncStatusResponse;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Singleton
public class UserMergeRequestServiceImpl implements UserMergeRequestService {
    private static final int MAX_UPDATE_ATTEMPTS = 8;
    private static final String MERGED = "merged";
    private static final Set<String> ALL_STATES = Set.of("open", MERGED, "closed", "all");

    private final Clock clock;
    private final UserChangeRequestStore associationStore;
    private final ReviewStateStore reviewStore;
    private final UserSyncStateStore syncStateStore;
    private final ChangeRequestService changeRequestService;

    @Inject
    public UserMergeRequestServiceImpl(final UserChangeRequestStore associationStore,
                                       final ReviewStateStore reviewStore,
                                       final UserSyncStateStore syncStateStore,
                                       final ChangeRequestService changeRequestService) {
        this(associationStore, reviewStore, syncStateStore, changeRequestService, Clock.systemUTC());
    }

    UserMergeRequestServiceImpl(final UserChangeRequestStore associationStore,
                                final ReviewStateStore reviewStore,
                                final UserSyncStateStore syncStateStore,
                                final ChangeRequestService changeRequestService,
                                final Clock clock) {
        this.clock = clock;
        this.associationStore = associationStore;
        this.reviewStore = reviewStore;
        this.syncStateStore = syncStateStore;
        this.changeRequestService = changeRequestService;
    }

    @Override
    public List<UserChangeRequest> associationsForUser(final String userId) {
        return associationStore.findByUser(userId);
    }

    @Override
    public List<UserChangeRequest> associationsForMergeRequest(final String mergeRequestId) {
        return associationStore.findByMergeRequest(mergeRequestId);
    }

    @Override
    public UserChangeRequest upsert(final String userId,
                                    final ChangeRequestRecord mergeRequest,
                                    final Set<MergeRequestRole> roles,
                                    final long seenAt,
                                    final boolean submittedReview) {
        final var id = UserChangeRequest.key(userId, mergeRequest.id());
        for (var attempt = 0; attempt < MAX_UPDATE_ATTEMPTS; attempt++) {
            final var current = associationStore.getVersioned(id);
            final var firstSeenAt = current.map(item -> item.value().firstSeenAt())
                    .orElse(seenAt);
            final var reviewed = submittedReview || current.map(item -> item.value().submittedReview()).orElse(false);
            final var effectiveRoles = EnumSet.noneOf(MergeRequestRole.class);
            effectiveRoles.addAll(roles);
            if (reviewed) {
                effectiveRoles.add(MergeRequestRole.REVIEWER);
            }
            final var association = new UserChangeRequest(
                    id, userId, mergeRequest.id(), effectiveRoles, !effectiveRoles.isEmpty() && !mergeRequest.projectArchived(),
                    mergeRequest.isOpen(), firstSeenAt, seenAt, mergeRequest.providerUpdatedAt(), reviewed);

            if (current.isEmpty()) {
                try {
                    associationStore.create(association);
                    return association;
                } catch (RuntimeException race) {
                    continue;
                }
            }

            try {
                associationStore.update(association, current.get().version());
                return association;
            } catch (ConcurrentUpdateException conflict) {
                // Re-read and retry.
            }
        }
        throw ArnoldError.raise(ArnoldErrorCode.CONFLICT_ERROR).build();
    }

    @Override
    public UserChangeRequest deactivate(final UserChangeRequest association,
                                        final ChangeRequestRecord mergeRequest,
                                        final long seenAt) {
        return upsert(association.userId(), mergeRequest, Set.of(), seenAt);
    }

    @Override
    public UserMergeRequestPageResponse list(final String userId,
                                             final String requestedRole,
                                             final int requestedLimit,
                                             final String cursor,
                                             final String state) {
        if (!"open".equals(state) && !MERGED.equals(state)) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("Invalid merge request state").build();
        }
        final var merged = MERGED.equals(state);
        final var cutoff = clock.millis() - Duration.ofDays(30).toMillis();
        final var role = parseRole(requestedRole);
        final var limit = Math.max(1, Math.min(100, requestedLimit));
        final var offset = decodeCursor(cursor);
        final var associations = associationsForUser(userId).stream()
                .filter(UserChangeRequest::active)
                .filter(item -> merged || item.open())
                .filter(item -> role == null || item.roles().contains(role))
                .toList();
        final var records = changeRequestService.records(
                associations.stream().map(UserChangeRequest::mergeRequestId).toList());
        final var ordered = associations.stream()
                .filter(item -> records.containsKey(item.mergeRequestId())
                        && !records.get(item.mergeRequestId()).projectArchived())
                .filter(item -> !merged || (MERGED.equalsIgnoreCase(records.get(item.mergeRequestId()).state())
                        && records.get(item.mergeRequestId()).mergedAt() >= cutoff))
                .sorted(Comparator.comparingLong((UserChangeRequest item) -> merged
                        ? records.get(item.mergeRequestId()).mergedAt()
                        : records.get(item.mergeRequestId()).providerUpdatedAt()).reversed()
                        .thenComparing(UserChangeRequest::mergeRequestId))
                .toList();
        final var pageAssociations = ordered.stream().skip(offset).limit(limit).toList();
        final var summaries = summaries(userId, pageAssociations.stream()
                .map(UserChangeRequest::mergeRequestId).toList());
        final var items = pageAssociations.stream().map(UserChangeRequest::mergeRequestId)
                .map(summaries::get).filter(java.util.Objects::nonNull).toList();
        final var next = offset + items.size() < ordered.size() ? encodeCursor(offset + items.size()) : null;
        return new UserMergeRequestPageResponse(items, next, syncResponses(userId));
    }

    @Override
    public UserMergeRequestPageResponse listAll(final String userId,
                                                final String requestedProvider,
                                                final String requestedState,
                                                final int requestedLimit,
                                                final String cursor) {
        final var provider = parseProvider(requestedProvider);
        final var state = requestedState == null || requestedState.isBlank() ? "open"
                : requestedState.trim().toLowerCase(Locale.ROOT);
        if (!ALL_STATES.contains(state)) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("Invalid merge request state").build();
        }
        final var limit = Math.max(1, Math.min(100, requestedLimit));
        final var offset = decodeCursor(cursor);
        // ponytail: full scan of stored change requests; move to the arnold.merge.requests ES projection or a
        // secondary index when the catalog outgrows an in-memory sort.
        final var ordered = changeRequestService.list().stream()
                .filter(record -> !record.projectArchived())
                .filter(record -> provider == null || record.provider() == provider)
                .filter(record -> matchesState(record, state))
                .sorted(Comparator.comparingLong(ChangeRequestRecord::providerUpdatedAt).reversed()
                        .thenComparing(ChangeRequestRecord::id))
                .map(ChangeRequestRecord::id)
                .toList();
        final var pageIds = ordered.stream().skip(offset).limit(limit).toList();
        final var summaries = summaries(userId, pageIds);
        final var items = pageIds.stream().map(summaries::get).filter(java.util.Objects::nonNull).toList();
        final var next = offset + pageIds.size() < ordered.size() ? encodeCursor(offset + pageIds.size()) : null;
        return new UserMergeRequestPageResponse(items, next, syncResponses(userId));
    }

    private static boolean matchesState(final ChangeRequestRecord record, final String state) {
        return switch (state) {
            case "open" -> record.isOpen();
            case MERGED -> MERGED.equalsIgnoreCase(record.state());
            case "closed" -> "closed".equalsIgnoreCase(record.state());
            default -> true;
        };
    }

    private static VersionControlProviderType parseProvider(final String value) {
        if (value == null || value.isBlank() || "all".equalsIgnoreCase(value)) {
            return null;
        }
        try {
            return VersionControlProviderType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("Invalid provider").build();
        }
    }

    @Override
    public Map<String, UserMergeRequestResponse> summaries(final String userId,
                                                           final Collection<String> mergeRequestIds) {
        if (mergeRequestIds.isEmpty()) {
            return Map.of();
        }
        final var ids = mergeRequestIds.stream().distinct().toList();
        final var records = changeRequestService.records(ids);
        final Map<String, ArnoldReview> reviews = reviewStore.get(ids);
        final var associations = associationsForUser(userId).stream()
                .filter(item -> ids.contains(item.mergeRequestId()))
                .collect(Collectors.toMap(UserChangeRequest::mergeRequestId, item -> item, (left, right) -> right));
        final var result = new LinkedHashMap<String, UserMergeRequestResponse>();
        ids.forEach(id -> {
            final var record = records.get(id);
            if (record == null || record.projectArchived()) {
                return;
            }
            final var association = associations.get(id);
            final var roles = association == null ? Set.<String>of() : association.roles().stream()
                                                                       .map(value -> value.name().toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
            final var review = reviews.get(id);
            final var reviewState = review == null ? record.state().toUpperCase(Locale.ROOT) : review.state().name();
            result.put(id, new UserMergeRequestResponse(changeRequestService.response(record), roles, reviewState,
                    record.isBlocked()));
        });
        return Map.copyOf(result);
    }

    private Map<String, UserSyncStatusResponse> syncResponses(final String userId) {
        return Arrays.stream(VersionControlProviderType.values()).collect(Collectors.toUnmodifiableMap(
                Enum::name, provider -> syncResponse(provider, userId)));
    }

    private UserSyncStatusResponse syncResponse(final VersionControlProviderType provider, final String userId) {
        final var state = syncStateStore.get(UserSyncState.key(provider, userId))
                .orElseGet(() -> UserSyncState.neverSynced(provider, userId));
        return new UserSyncStatusResponse(state.provider().name(), state.status().name(), state.lastAttemptAt(),
                state.lastSucceededAt(), state.nextDueAt(), state.failure(), state.status() == SyncStatus.FAILED);
    }

    private MergeRequestRole parseRole(final String value) {
        if (value == null || value.isBlank() || "all".equalsIgnoreCase(value)) {
            return null;
        }
        try {
            return MergeRequestRole.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("Invalid merge request role").build();
        }
    }

    private int decodeCursor(final String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            final var offset = Integer.parseInt(new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8));
            if (offset < 0) throw new IllegalArgumentException("Negative cursor");
            return offset;
        } catch (RuntimeException invalid) {
            throw ArnoldError.raise(ArnoldErrorCode.WRONG_INPUT_ERROR).message("Invalid cursor").build();
        }
    }

    private String encodeCursor(final int offset) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Integer.toString(offset).getBytes(StandardCharsets.UTF_8));
    }

}
