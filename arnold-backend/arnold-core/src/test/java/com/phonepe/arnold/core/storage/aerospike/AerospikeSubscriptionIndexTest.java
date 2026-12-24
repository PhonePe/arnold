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

package com.phonepe.arnold.core.storage.aerospike;

import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.AerospikeException;
import com.aerospike.client.policy.WritePolicy;
import com.aerospike.client.query.Statement;
import com.aerospike.client.task.IndexTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.model.persona.PersonaSubscription;
import com.phonepe.arnold.core.model.vcs.ForgeProject;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AerospikeSubscriptionIndexTest {
    @Test
    void testRecordDetails_shouldReplaceReferenceBinEvenAfterLastMembershipOrAncestorIsRemoved() throws Exception {
        final var client = mock(IAerospikeClient.class);
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        when(client.createIndex(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(mock(IndexTask.class));
        final var mapper = new ObjectMapper();
        final var set = new NamespaceSet("test", "scope");
        final var subscriptions = new AerospikePersonaSubscriptionStore(client, new NamespaceSet("test", "arnold-persona-subscription-v1"),
                new NamespaceSet("test", "arnold-persona-sub-audit-v1"), mapper);
        final var projects = new AerospikeForgeProjectStore(client, set, mapper);
        final var legacy = mapper.readValue("""
                {"id":"github:3","provider":"GITHUB","ownerKey":"github:github_org:2","status":"RESOLVED"}
                """, ForgeProject.class);
        assertNull(legacy.ancestorKeys());
        for (final var refs : List.of(List.of("a", "b"), List.<String>of())) {
            final var scope = new PersonaSubscription("personal:user", refs, "user", 1, 1, "b", !refs.isEmpty());
            assertEquals(refs, subscriptions.recordDetails(scope, null).bins()[1].value.getObject());
            assertEquals(legacy.ownerKey() == null ? List.of() : List.of(legacy.ownerKey()),
                    projects.recordDetails(legacy.withAncestors(refs), null).bins()[1].value.getObject());
        }
        when(client.query(any(), any(Statement.class))).thenThrow(new AerospikeException("index unavailable"));
        assertThrows(AerospikeException.class, () -> projects.getByRefId("a"));
        assertThrows(AerospikeException.class, () -> subscriptions.getByRefId("b"));
    }
}
