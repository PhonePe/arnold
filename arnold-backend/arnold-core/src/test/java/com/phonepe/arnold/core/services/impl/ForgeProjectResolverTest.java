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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.phonepe.arnold.core.ArnoldCoreConfiguration;
import com.phonepe.arnold.core.config.GitHubConfiguration;
import com.phonepe.arnold.core.config.GitLabConfiguration;
import com.phonepe.arnold.core.exception.ArnoldError;
import com.phonepe.arnold.core.model.vcs.ForgeGroup;
import com.phonepe.arnold.core.model.vcs.VersionControlCredential;
import com.phonepe.arnold.core.provider.github.GitHubClient;
import com.phonepe.arnold.core.provider.github.GitHubIntegration;
import com.phonepe.arnold.core.provider.gitlab.GitLabClientImpl;
import com.phonepe.arnold.core.services.GitLabOAuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITHUB;
import static com.phonepe.arnold.core.model.vcs.VersionControlProviderType.GITLAB;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ForgeProjectResolverTest {
    private final WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    private final ArnoldCoreConfiguration config = new ArnoldCoreConfiguration();
    private final GitLabOAuthService oauth = mock(GitLabOAuthService.class);
    private final GitHubIntegration github = mock(GitHubIntegration.class);
    private ForgeProjectResolver resolver;

    @BeforeEach
    void setUp() {
        server.start();
        final var mapper = new ObjectMapper();
        config.setGitlabConfiguration(new GitLabConfiguration(server.baseUrl(), "id", "secret", "cb", 0, 0, 1000));
        final var gl = new GitLabClientImpl(config.getGitlabConfiguration(), mapper);
        final var gh = new GitHubConfiguration();
        gh.setApiUrl(server.baseUrl());
        when(github.client()).thenReturn(new GitHubClient(gh, mapper));
        when(github.appConfigured()).thenReturn(true);
        when(github.installationToken("old/repo", 17)).thenReturn("authorized");
        resolver = new ForgeProjectResolver(config, () -> gl, () -> oauth, github);
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void testResolve_shouldFollowOnlyOwningGitLabAncestors_whenObservedWithUserCredential() {
        when(oauth.validCredential("alice")).thenReturn(new VersionControlCredential(null, "alice", GITLAB, null,
                "authorized", null, null, null, null, null, null, 0, 0));
        when(oauth.validCredential("bob")).thenReturn(new VersionControlCredential(null, "bob", GITLAB, null,
                "limited", null, null, null, null, null, null, 0, 0));
        ok("/api/v4/projects/17", """
                {"id":17,"path_with_namespace":"acme/sub/repo","archived":true,
                 "namespace":{"id":2,"kind":"group","name":"Subgroup","full_path":"acme/sub","parent_id":1}}""");
        ok("/api/v4/groups/1?with_projects=false", """
                {"id":1,"name":"Acme","full_path":"acme","parent_id":null}""");
        server.stubFor(get(urlEqualTo("/api/v4/projects/17")).withHeader("Authorization", equalTo("Bearer limited"))
                .willReturn(aResponse().withStatus(403)));
        final var result = resolver.resolveWithUsers(GITLAB, "17", "ignored/old", List.of("bob", "alice"));
        assertEquals("acme/sub/repo", result.path());
        assertEquals(Boolean.TRUE, result.archived());
        assertEquals(ForgeGroup.key(GITLAB, "GITLAB_GROUP", "2"), result.ownerKey());
        assertEquals(result.groups().get(1).id(), result.groups().get(0).parentKey());
        assertNull(result.groups().get(1).parentKey());
        assertEquals(3, server.getAllServeEvents().size());
    }

    @Test
    void testResolve_shouldSeparateOwnerFromVisibleTeamsAndAncestors_whenOrgOwnsRepo() {
        org();
        ok("/repos/acme/repo/teams?per_page=100&page=1", """
                [{"id":3,"name":"Dev","slug":"dev","parent":{"id":5}},
                 {"id":4,"name":"Ops","slug":"ops","parent":{"id":5}}]""");
        ok("/organizations/1/team/5", """
                {"id":5,"name":"Platform","slug":"platform","parent":null}""");
        final var result = resolver.resolve(GITHUB, "17", "old/repo");
        assertEquals("acme/repo", result.path());
        assertEquals(ForgeGroup.key(GITHUB, "GITHUB_ORG", "1"), result.ownerKey());
        assertEquals(List.of(ForgeGroup.key(GITHUB, "GITHUB_TEAM", "3"), ForgeGroup.key(GITHUB, "GITHUB_TEAM", "4")),
                result.teamKeys());
        assertEquals(4, result.groups().size());
        final var parent = result.groups().get(3);
        assertEquals(parent.id(), result.groups().get(1).parentKey());
        assertEquals(parent.id(), result.groups().get(2).parentKey());
        assertEquals(result.ownerKey(), parent.parentKey());
        assertFalse(result.teamsComplete());
        assertEquals(3, server.getAllServeEvents().size());
    }

    @Test
    void testResolve_shouldKeepOwnerAndDistinguishTeamDenialFromThrottling() {
        org();
        final var teams = "/repos/acme/repo/teams?per_page=100&page=1";
        server.stubFor(get(urlEqualTo(teams)).willReturn(aResponse().withStatus(403)));
        final var result = resolver.resolve(GITHUB, "17", "old/repo");
        assertNotNull(result.ownerKey());
        assertFalse(result.teamsComplete());
        server.stubFor(get(urlEqualTo(teams)).willReturn(aResponse().withStatus(403)
                .withHeader("Retry-After", "60")));
        assertThrows(ArnoldError.class, () -> resolver.resolve(GITHUB, "17", "old/repo"));
    }

    @Test
    void testResolve_shouldRejectDifferentRepositoryId_whenResolvingPathHint() {
        when(github.installationToken("new/repo", 17)).thenReturn("authorized");
        ok("/repositories/17", """
                {"id":18,"full_name":"new/repo","owner":{"type":"User"}}""");
        assertThrows(IllegalStateException.class, () -> resolver.resolve(GITHUB, "17", "new/repo"));
    }

    @Test
    void testResolve_shouldDistinguishPersonalFromInaccessible_withoutGlobalListings() {
        ok("/repositories/17", """
                {"id":17,"full_name":"alice/repo","owner":{"id":1,"login":"alice","type":"User"}}""");
        final var result = resolver.resolve(GITHUB, "17", "old/repo");
        assertTrue(result.teamsComplete());
        assertNull(result.ownerKey());
        assertThrows(ForgeProjectResolver.Inaccessible.class, () -> resolver.resolve(GITLAB, "17", "old/repo"));
        server.stubFor(get(urlEqualTo("/repositories/17")).willReturn(aResponse().withStatus(404)));
        assertThrows(ForgeProjectResolver.Inaccessible.class, () -> resolver.resolve(GITHUB, "17", "old/repo"));
        assertEquals(2, server.getAllServeEvents().size());
    }

    private void org() {
        ok("/repositories/17", """
                {"id":17,"full_name":"acme/repo","archived":false,
                 "owner":{"id":1,"login":"acme","type":"Organization"}}""");
    }

    private void ok(final String path, final String body) {
        server.stubFor(get(urlEqualTo(path)).withHeader("Authorization", equalTo("Bearer authorized"))
                .willReturn(aResponse().withBody(body)));
    }
}
