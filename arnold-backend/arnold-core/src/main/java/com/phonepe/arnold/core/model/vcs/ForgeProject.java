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

package com.phonepe.arnold.core.model.vcs;

import com.livetheoogway.crudstore.core.Id;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

public record ForgeProject(String id, VersionControlProviderType provider, String externalId,
                           String path, Boolean archived, String ownerKey, List<String> teamKeys,
                           boolean teamsComplete, long observedRevision, long resolvedAt,
                           Status status, long retryAt, int failures, String observedUserId,
                           String pathHint, long observedAt, List<String> observedUserIds,
                           List<String> ancestorKeys) implements Id {
    public enum Status { PENDING, RESOLVED, INACCESSIBLE }

    public ForgeProject {
        observedUserIds = Stream.concat(Stream.of(observedUserId),
                        observedUserIds == null ? Stream.empty() : observedUserIds.stream())
                .filter(Objects::nonNull).distinct().toList();
    }

    public static ForgeProject observed(ChangeRequestRecord change, List<String> userIds) {
        return new ForgeProject(key(change), change.provider(), change.repositoryId(), change.repositoryPath(),
                null, null, List.of(), false, change.providerUpdatedAt(), 0, Status.PENDING, 0, 0, null,
                null, change.lastSyncedAt(), userIds, List.of());
    }

    public static String key(ChangeRequestRecord change) {
        return change.provider().name().toLowerCase(Locale.ROOT) + ":" + change.repositoryId();
    }

    public String lookupPath() {
        return pathHint == null ? path : pathHint;
    }

    public ForgeProject refresh(ChangeRequestRecord change, long staleBefore, List<String> userIds) {
        final var candidates = Stream.concat(observedUserIds.stream(), userIds.stream()).distinct().toList();
        final boolean newCredential = candidates.size() > observedUserIds.size();
        // A PR revision orders that PR's fields, not repository paths observed on other PRs.
        final boolean moved = change.lastSyncedAt() > observedAt && change.repositoryPath() != null
                && !change.repositoryPath().isBlank() && !change.repositoryPath().equals(lookupPath());
        final boolean retryNow = moved || newCredential && (status != Status.RESOLVED || observedUserIds.isEmpty());
        final var nextStatus = retryNow || status == Status.RESOLVED && resolvedAt <= staleBefore
                ? Status.PENDING : status;
        if (nextStatus == status && !moved && !newCredential) {
            return this;
        }
        return new ForgeProject(id, provider, externalId, path,
                archived, ownerKey, teamKeys, teamsComplete,
                Math.max(observedRevision, change.providerUpdatedAt()), resolvedAt, nextStatus,
                retryNow ? 0 : retryAt, retryNow ? 0 : failures, observedUserId,
                moved ? change.repositoryPath() : pathHint, moved ? change.lastSyncedAt() : observedAt, candidates, ancestorKeys);
    }

    public ForgeProject resolved(CatalogDetails details, long now) {
        final var teams = details.teamsComplete() || !Objects.equals(ownerKey, details.ownerKey())
                ? details.teamKeys() : Stream.concat(teamKeys.stream(), details.teamKeys().stream()).distinct().toList();
        return new ForgeProject(id, provider, externalId, details.path(), details.archived(), details.ownerKey(),
                teams, details.teamsComplete(), observedRevision, now, Status.RESOLVED, 0, 0, observedUserId,
                null, observedAt, observedUserIds,
                details.groups().stream().filter(ForgeGroup::namespace).map(ForgeGroup::id).toList());
    }

    public ForgeProject retry(boolean inaccessible, long when) {
        return new ForgeProject(id, provider, externalId, path, archived, ownerKey, teamKeys, false, observedRevision,
                resolvedAt, inaccessible ? Status.INACCESSIBLE : Status.PENDING, when, Math.min(20, failures + 1),
                observedUserId, pathHint, observedAt, observedUserIds, ancestorKeys);
    }

    public ForgeProject withAncestors(List<String> ancestors) {
        return new ForgeProject(id, provider, externalId, path, archived, ownerKey, teamKeys, teamsComplete,
                observedRevision, resolvedAt, status, retryAt, failures, observedUserId, pathHint, observedAt,
                observedUserIds, ancestors);
    }

    public ForgeProject withTeamRetry(long when) {
        return new ForgeProject(id, provider, externalId, path, archived, ownerKey, teamKeys, teamsComplete,
                observedRevision, resolvedAt, status, when, failures, observedUserId, pathHint, observedAt,
                observedUserIds, ancestorKeys);
    }
}
