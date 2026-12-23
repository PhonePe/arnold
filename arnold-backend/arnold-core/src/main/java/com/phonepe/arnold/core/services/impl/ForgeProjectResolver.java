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

import com.fasterxml.jackson.databind.JsonNode;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.exception.ArnoldErrorCode;
import com.phonepe.arnold.core.model.vcs.CatalogDetails;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
import com.phonepe.arnold.core.model.vcs.VersionControlProviderType;
import com.phonepe.arnold.core.provider.github.GitHubClient;
import com.phonepe.arnold.core.provider.github.GitHubIntegration;
import com.phonepe.arnold.core.provider.gitlab.GitLabClient;
import com.phonepe.arnold.core.services.GitLabOAuthService;
import com.phonepe.arnold.core.services.RepositorySyncProvider;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITHUB;
import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITLAB;

@Singleton
public class ForgeProjectResolver {
    private static final String GROUP = "GITLAB_GROUP";
    private static final String ORG = "GITHUB_ORG";
    private static final String TEAM = "GITHUB_TEAM";
    private static final int MAX_LOOKUPS = 100;
    private final ArnoldCoreConfiguration config;
    private final Provider<GitLabClient> gitlab;
    private final Provider<GitLabOAuthService> oauth;
    private final GitHubIntegration github;

    @Inject
    public ForgeProjectResolver(final ArnoldCoreConfiguration config, final Provider<GitLabClient> gitlab,
                                final Provider<GitLabOAuthService> oauth, final GitHubIntegration github) {
        this.config = config;
        this.gitlab = gitlab;
        this.oauth = oauth;
        this.github = github;
    }

    public static class Inaccessible extends RuntimeException {
        public Inaccessible() {
        }

        private Inaccessible(ArnoldError cause) {
            super(cause);
        }
    }

    public CatalogDetails resolve(final VersionControlProviderType provider, final String repositoryId,
                                  final String path) {
        return resolve(provider, repositoryId, path, null);
    }

    public CatalogDetails resolve(final VersionControlProviderType provider, final String repositoryId,
                                  final String path, final String userId) {
        return resolveWithUsers(provider, repositoryId, path, userId == null ? List.of() : List.of(userId));
    }

    public CatalogDetails resolveAncestry(final VersionControlProviderType provider, final String repositoryId,
                                          final String path, final List<String> userIds) {
        return resolve(provider, repositoryId, path, userIds, false);
    }

    public CatalogDetails resolveWithUsers(final VersionControlProviderType provider, final String repositoryId,
                                           final String path, final List<String> userIds) {
        return resolve(provider, repositoryId, path, userIds, true);
    }

    private CatalogDetails resolve(final VersionControlProviderType provider, final String repositoryId,
                                   final String path, final List<String> userIds, final boolean includeTeams) {
        final long id = Long.parseLong(repositoryId);
        try {
            if (provider == GITHUB) {
                if (!github.appConfigured() || !repoPath(path)) {
                    throw new Inaccessible();
                }
                return github(id, github.installationToken(path, id), includeTeams);
            }
            final var gl = config.getGitlabConfiguration();
            if (gl == null) {
                throw new Inaccessible();
            }
            ArnoldError denied = null;
            if (gl.serviceToken() != null && !gl.serviceToken().isBlank()) {
                try {
                    return gitlab(id, gl.serviceToken());
                } catch (ArnoldError e) {
                    if (!denied(e)) {
                        throw e;
                    }
                    denied = e;
                }
            }
            for (final var userId : userIds) {
                try {
                    return gitlab(id, oauth.get().validCredential(userId).accessToken());
                } catch (ArnoldError e) {
                    if (!denied(e)) {
                        throw e;
                    }
                    denied = e;
                }
            }
            throw new Inaccessible(denied);
        } catch (ArnoldError e) {
            if (denied(e)) {
                throw new Inaccessible(e);
            }
            throw e;
        }
    }

    private CatalogDetails gitlab(final long id, final String token) {
        final var client = gitlab.get();
        final var project = client.project(id, token);
        verifyId(project, id);
        final var path = text(project, "path_with_namespace");
        final var archived = archived(project);
        final var namespace = project.path("namespace");
        if ("user".equals(text(namespace, "kind"))) {
            return new CatalogDetails(path, archived, null, List.of(), List.of(), true);
        }
        if (!"group".equals(text(namespace, "kind"))) {
            throw invalid();
        }
        final var groups = new ArrayList<ForgeGroup>();
        final var seen = new HashSet<Long>();
        long next = id(namespace);
        final var owner = key(GITLAB, GROUP, next);
        var node = namespace.has("parent_id") ? namespace : client.group(next, token);
        while (true) {
            if (!seen.add(next) || seen.size() > MAX_LOOKUPS) {
                throw invalid();
            }
            verifyId(node, next);
            final var parent = node.required("parent_id");
            final var parentId = parent.isNull() ? null : numericId(parent);
            groups.add(group(GITLAB, GROUP, next, text(node, "name"), text(node, "full_path"),
                    parentId == null ? null : key(GITLAB, GROUP, parentId)));
            if (parentId == null) {
                return new CatalogDetails(path, archived, owner, groups, List.of(), true);
            }
            next = parentId;
            node = client.group(next, token);
        }
    }

    private CatalogDetails github(final long id, final String token, final boolean includeTeams) {
        final var client = github.client();
        final var repo = client.catalogRepository(id, token);
        verifyId(repo, id);
        final var path = text(repo, "full_name");
        if (!repoPath(path)) {
            throw invalid();
        }
        final var owner = repo.path("owner");
        final var archived = archived(repo);
        if ("User".equals(text(owner, "type"))) {
            return new CatalogDetails(path, archived, null, List.of(), List.of(), true);
        }
        if (!"Organization".equals(text(owner, "type"))) {
            throw invalid();
        }
        final var login = text(owner, "login");
        final var org = group(GITHUB, ORG, id(owner), login, login, null);
        if (!includeTeams) {
            return new CatalogDetails(path, archived, org.id(), List.of(org), List.of(), false);
        }
        final var groups = new ArrayList<ForgeGroup>();
        groups.add(org);
        final var direct = new LinkedHashSet<String>();
        final var nodes = new LinkedHashMap<Long, JsonNode>();
        try {
            for (int page = 1; page <= MAX_LOOKUPS; page++) {
                final var teams = client.repositoryTeams(path, page, token);
                if (!teams.isArray()) {
                    throw invalid();
                }
                for (final var team : teams) {
                    final var teamId = id(team);
                    direct.add(key(GITHUB, TEAM, teamId));
                    nodes.put(teamId, team);
                }
                if (teams.size() < 100) {
                    break;
                }
            }
        } catch (ArnoldError e) {
            if (!denied(e)) {
                throw e;
            }
        }
        addTeams(client, token, org, nodes, groups);
        // GitHub filters repository teams by visibility, even on a successfully exhausted listing.
        return new CatalogDetails(path, archived, org.id(), groups, List.copyOf(direct), false);
    }

    private static void addTeams(final GitHubClient client, final String token, final ForgeGroup org,
                                 final LinkedHashMap<Long, JsonNode> nodes, final List<ForgeGroup> groups) {
        final var pending = new ArrayDeque<>(nodes.values());
        int lookups = 0;
        while (!pending.isEmpty()) {
            var team = pending.remove();
            final var teamId = id(team);
            if (!team.has("parent") || !team.hasNonNull("name") || !team.hasNonNull("slug")) {
                if (++lookups > MAX_LOOKUPS) {
                    continue;
                }
                try {
                    team = client.organizationTeam(Long.parseLong(org.externalId()), teamId, token);
                } catch (ArnoldError e) {
                    if (!denied(e)) {
                        throw e;
                    }
                    continue;
                }
            }
            verifyId(team, teamId);
            final var parent = team.required("parent");
            final var parentKey = parent.isNull() ? org.id() : key(GITHUB, TEAM, id(parent));
            groups.add(group(GITHUB, TEAM, teamId, text(team, "name"), org.path() + "/" + text(team, "slug"), parentKey));
            if (!parent.isNull() && nodes.putIfAbsent(id(parent), parent) == null) {
                pending.add(parent);
            }
        }
    }

    private static boolean denied(final ArnoldError e) {
        final var code = e.getErrorCode();
        final var status = e.getContext() == null ? null : e.getContext().get("httpStatus");
        return !RepositorySyncProvider.rateLimited(e) && (Integer.valueOf(401).equals(status)
                || Integer.valueOf(403).equals(status) || RepositorySyncProvider.notFound(e)
                || code == ArnoldErrorCode.AUTH_ERROR || code == ArnoldErrorCode.FORBIDDEN_ERROR
                || GitHubIntegration.isAppAuthenticationFailure(e));
    }

    private static boolean repoPath(final String path) {
        return path != null && path.matches("[\\w-][\\w.-]*/(?!\\.{1,2}$)[\\w.-]+");
    }

    private static ForgeGroup group(final VersionControlProviderType provider, final String kind, final long id,
                                    final String name, final String path, final String parent) {
        return new ForgeGroup(key(provider, kind, id), provider, kind, Long.toString(id), name, path, parent);
    }

    private static String key(final VersionControlProviderType provider, final String kind, final long id) {
        return ForgeGroup.key(provider, kind, Long.toString(id));
    }

    private static Boolean archived(final JsonNode node) {
        return node.path("archived").isBoolean() ? node.get("archived").booleanValue() : null;
    }

    private static String text(final JsonNode node, final String field) {
        final var value = node.path(field).textValue();
        if (value == null || value.isBlank()) {
            throw invalid();
        }
        return value;
    }

    private static long id(final JsonNode node) {
        return numericId(node.path("id"));
    }

    private static long numericId(final JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) {
            throw invalid();
        }
        return value.longValue();
    }

    private static void verifyId(final JsonNode node, final long expected) {
        if (id(node) != expected) {
            throw invalid();
        }
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("Incomplete or inconsistent forge project metadata");
    }
}
