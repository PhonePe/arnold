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
                           Status status, long retryAt, int failures, String observedUserId) implements Id {
    public enum Status { PENDING, RESOLVED, INACCESSIBLE }

    public static ForgeProject observed(ChangeRequestRecord change, String userId) {
        final var id = change.provider().name().toLowerCase(Locale.ROOT) + ":" + change.repositoryId();
        return new ForgeProject(id, change.provider(), change.repositoryId(), change.repositoryPath(),
                null, null, List.of(), false, change.providerUpdatedAt(), 0, Status.PENDING, 0, 0, userId);
    }

    public ForgeProject refresh(ChangeRequestRecord change, long staleBefore, String userId) {
        final boolean newer = change.providerUpdatedAt() > observedRevision;
        final boolean newCredential = userId != null && (observedUserId == null || status == Status.INACCESSIBLE)
                && !userId.equals(observedUserId);
        // An MR contains a snapshot of the repo, not a version of its metadata.
        final boolean updateSnapshot = newer && resolvedAt == 0 && change.repositoryPath() != null;
        final String nextPath = updateSnapshot ? change.repositoryPath() : path;
        final var nextStatus = newCredential || status == Status.RESOLVED && resolvedAt <= staleBefore
                ? Status.PENDING : status;
        if (nextStatus == status && !updateSnapshot && !newCredential) {
            return this;
        }
        return new ForgeProject(id, provider, externalId, nextPath, archived, ownerKey, teamKeys, teamsComplete,
                Math.max(observedRevision, change.providerUpdatedAt()), resolvedAt, nextStatus,
                newCredential ? 0 : retryAt, newCredential ? 0 : failures, newCredential ? userId : observedUserId);
    }

    public ForgeProject resolved(CatalogDetails details, long now) {
        final var teams = details.teamsComplete() || !Objects.equals(ownerKey, details.ownerKey())
                ? details.teamKeys() : Stream.concat(teamKeys.stream(), details.teamKeys().stream()).distinct().toList();
        return new ForgeProject(id, provider, externalId, details.path(), details.archived(), details.ownerKey(),
                teams, details.teamsComplete(), observedRevision, now, Status.RESOLVED, 0, 0, observedUserId);
    }

    public ForgeProject retry(boolean inaccessible, long when) {
        return new ForgeProject(id, provider, externalId, path, archived, ownerKey, teamKeys, false, observedRevision,
                resolvedAt, inaccessible ? Status.INACCESSIBLE : Status.PENDING, when, Math.min(20, failures + 1), observedUserId);
    }
}
