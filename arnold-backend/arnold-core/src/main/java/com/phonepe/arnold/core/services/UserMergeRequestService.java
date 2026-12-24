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

package com.phonepe.arnold.core.services;

import com.phonepe.arnold.core.model.vcs.ChangeRequestRecord;
import com.phonepe.arnold.core.model.vcs.MergeRequestRole;
import com.phonepe.arnold.core.model.vcs.UserChangeRequest;
import com.phonepe.arnold.models.mergerequest.UserMergeRequestPageResponse;
import com.phonepe.arnold.models.mergerequest.UserMergeRequestResponse;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface UserMergeRequestService {
    List<UserChangeRequest> associationsForUser(String userId);

    List<UserChangeRequest> associationsForMergeRequest(String mergeRequestId);

    default UserChangeRequest upsert(String userId, ChangeRequestRecord mergeRequest, Set<MergeRequestRole> roles,
                                     long seenAt) {
        return upsert(userId, mergeRequest, roles, seenAt, false);
    }

    UserChangeRequest upsert(String userId, ChangeRequestRecord mergeRequest, Set<MergeRequestRole> roles, long seenAt,
                             boolean submittedReview);

    UserChangeRequest deactivate(UserChangeRequest association, ChangeRequestRecord mergeRequest, long seenAt);

    default UserMergeRequestPageResponse list(String userId, String role, int limit, String cursor) {
        return list(userId, role, limit, cursor, "open");
    }

    UserMergeRequestPageResponse list(String userId, String role, int limit, String cursor, String state);

    /**
     * Lists stored change requests across every synced repository, newest provider update first. Roles are those of
     * {@code userId} and empty when the user is not involved.
     *
     * @param provider {@code GITLAB}, {@code GITHUB} or null for both
     * @param state    {@code open}, {@code merged}, {@code closed} or {@code all}
     */
    UserMergeRequestPageResponse listAll(String userId, String provider, String state, int limit, String cursor);

    Map<String, UserMergeRequestResponse> summaries(String userId, Collection<String> mergeRequestIds);
}
