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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.livetheoogway.crudstore.core.Id;
import com.phonepe.arnold.models.mergerequest.MergeRequestResponse;
import lombok.With;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

public record ChangeRequestRecord(
        String id,
        VersionControlProviderType provider,
        String repositoryId,
        String providerId,
        long number,
        String repositoryPath,
        String title,
        String description,
        String webUrl,
        String sourceBranch,
        String targetBranch,
        String headSha,
        String state,
        String mergeStatus,
        boolean draft,
        Long authorId,
        String authorName,
        List<Long> assigneeIds,
        List<String> assigneeNames,
        List<Long> reviewerIds,
        List<String> reviewerNames,
        @With List<String> reviewerStates,
        List<String> labels,
        long createdAt,
        long mergedAt,
        long closedAt,
        boolean hasConflicts,
        boolean blockingDiscussionsResolved,
        long providerUpdatedAt,
        long lastSyncedAt,
        @With boolean projectArchived,
        @With String catalogUserId,
        @With List<String> catalogUserIds
) implements Id {

    @JsonCreator
    public ChangeRequestRecord {
        assigneeIds = assigneeIds == null ? List.of() : List.copyOf(assigneeIds);
        assigneeNames = assigneeNames == null ? List.of() : List.copyOf(assigneeNames);
        reviewerIds = reviewerIds == null ? List.of() : List.copyOf(reviewerIds);
        reviewerNames = reviewerNames == null ? List.of() : List.copyOf(reviewerNames);
        reviewerStates = reviewerStates == null ? List.of() : List.copyOf(reviewerStates);
        labels = labels == null ? List.of() : List.copyOf(labels);
        catalogUserIds = Stream.concat(Stream.of(catalogUserId),
                        catalogUserIds == null ? Stream.empty() : catalogUserIds.stream())
                .filter(Objects::nonNull).filter(userId -> !userId.isBlank()).distinct().toList();
    }

    public ChangeRequestRecord(@JsonProperty("id") final String id,
                               @JsonProperty("provider") final VersionControlProviderType provider,
                               @JsonProperty("repositoryId") final String repositoryId,
                               @JsonProperty("providerId") final String providerId,
                               @JsonProperty("number") final long number,
                               @JsonProperty("repositoryPath") final String repositoryPath,
                               @JsonProperty("title") final String title,
                               @JsonProperty("description") final String description,
                               @JsonProperty("webUrl") final String webUrl,
                               @JsonProperty("sourceBranch") final String sourceBranch,
                               @JsonProperty("targetBranch") final String targetBranch,
                               @JsonProperty("headSha") final String headSha,
                               @JsonProperty("state") final String state,
                               @JsonProperty("mergeStatus") final String mergeStatus,
                               @JsonProperty("draft") final boolean draft,
                               @JsonProperty("authorId") final Long authorId,
                               @JsonProperty("authorName") final String authorName,
                               @JsonProperty("assigneeIds") final List<Long> assigneeIds,
                               @JsonProperty("assigneeNames") final List<String> assigneeNames,
                               @JsonProperty("reviewerIds") final List<Long> reviewerIds,
                               @JsonProperty("reviewerNames") final List<String> reviewerNames,
                               @JsonProperty("reviewerStates") final List<String> reviewerStates,
                               @JsonProperty("labels") final List<String> labels,
                               @JsonProperty("createdAt") final long createdAt,
                               @JsonProperty("mergedAt") final long mergedAt,
                               @JsonProperty("closedAt") final long closedAt,
                               @JsonProperty("hasConflicts") final boolean hasConflicts,
                               @JsonProperty("blockingDiscussionsResolved") final boolean blockingDiscussionsResolved,
                               @JsonProperty("providerUpdatedAt") final long providerUpdatedAt,
                               @JsonProperty("lastSyncedAt") final long lastSyncedAt,
                               @JsonProperty("projectArchived") final boolean projectArchived) {
        this(id, provider, repositoryId, providerId, number, repositoryPath, title, description, webUrl, sourceBranch,
                targetBranch, headSha, state, mergeStatus, draft, authorId, authorName, assigneeIds, assigneeNames,
                reviewerIds, reviewerNames, reviewerStates, labels, createdAt, mergedAt, closedAt, hasConflicts,
                blockingDiscussionsResolved, providerUpdatedAt, lastSyncedAt, projectArchived, null, null);
    }

    public ChangeRequestRecord(final String id,
                               final VersionControlProviderType provider,
                               final String repositoryId,
                               final String providerId,
                               final long number,
                               final String repositoryPath,
                               final String title,
                               final String description,
                               final String webUrl,
                               final String sourceBranch,
                               final String targetBranch,
                               final String headSha,
                               final String state,
                               final String mergeStatus,
                               final boolean draft,
                               final Long authorId,
                               final List<Long> assigneeIds,
                               final List<Long> reviewerIds,
                               final List<String> labels,
                               final long providerUpdatedAt,
                               final long lastSyncedAt) {
        this(id, provider, repositoryId, providerId, number, repositoryPath, title, description, webUrl,
                sourceBranch, targetBranch, headSha, state, mergeStatus, draft, authorId, null, assigneeIds,
                List.of(), reviewerIds, List.of(), List.of(), labels, 0, 0, 0, false, true,
                providerUpdatedAt, lastSyncedAt, false);
    }

    @JsonIgnore
    public boolean isReadyToMerge() {
        return !projectArchived && !draft && isOpen() && !isBlocked()
                && "mergeable".equalsIgnoreCase(mergeStatus);
    }

    @JsonIgnore
    public boolean isOpen() {
        return "opened".equalsIgnoreCase(state) || "open".equalsIgnoreCase(state);
    }

    @JsonIgnore
    public boolean isBlocked() {
        final var status = mergeStatus == null ? "" : mergeStatus.toLowerCase(Locale.ROOT);
        return hasConflicts || !blockingDiscussionsResolved || switch (status) {
            case "cannot_be_merged", "conflict", "discussions_not_resolved", "not_approved", "ci_must_pass",
                    "ci_still_running", "commits_status", "draft_status", "external_status_checks",
                    "jira_association_missing", "merge_request_blocked", "merge_time", "need_rebase",
                    "not_open", "policies_denied", "requested_changes", "security_policy_violations",
                    "status_checks_must_pass", "security_policy_pipeline_check", "locked_paths", "locked_lfs_files",
                    "title_regex" -> true;
            default -> false;
        };
    }

    public static String key(final VersionControlProviderType provider, final String repositoryId, final long number) {
        return provider.name().toLowerCase() + ":" + repositoryId + ":" + number;
    }

    public static ChangeRequestRecord fromResponse(final MergeRequestResponse change, final boolean archived) {
        final var provider = change.provider() == null ? VersionControlProviderType.GITLAB
                : VersionControlProviderType.valueOf(change.provider().toUpperCase(Locale.ROOT));
        return new ChangeRequestRecord(change.id(), provider, change.repositoryId(), change.providerId(),
                change.number(), change.repositoryPath(), change.title(), change.description(), change.webUrl(),
                change.sourceBranch(), change.targetBranch(), change.headSha(), change.state(), change.mergeStatus(),
                change.draft(), change.authorId(), change.authorName(), change.assigneeIds(), change.assigneeNames(),
                change.reviewerIds(), change.reviewerNames(), List.of(), change.labels(), change.createdAt(),
                change.mergedAt(), change.closedAt(), change.hasConflicts(), change.blockingDiscussionsResolved(),
                change.providerUpdatedAt(), change.lastSyncedAt(), archived);
    }
}
