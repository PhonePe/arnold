package com.phonepe.arnold.core.storage.aerospike;

import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.policy.Policy;
import com.aerospike.client.policy.QueryPolicy;
import com.aerospike.client.policy.ScanPolicy;
import com.aerospike.client.policy.WritePolicy;
import com.aerospike.client.task.IndexTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.model.analysis.AnalysisRun;
import com.phonepe.arnold.models.analysis.ExecutionOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AerospikeAnalysisRunStoreTest {
    private AerospikeAnalysisRunStore store;

    @BeforeEach
    void setUp() {
        final var client = mock(IAerospikeClient.class);
        when(client.getWritePolicyDefault()).thenReturn(new WritePolicy());
        when(client.getReadPolicyDefault()).thenReturn(new Policy());
        when(client.getQueryPolicyDefault()).thenReturn(new QueryPolicy());
        when(client.getScanPolicyDefault()).thenReturn(new ScanPolicy());
        when(client.createIndex(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(mock(IndexTask.class));
        store = spy(new AerospikeAnalysisRunStore(client, new NamespaceSet("arnold", "test"), new ObjectMapper()));
    }

    @Test
    void testSelectedCopilotModel_shouldReturnModel_whenRunSelectedCopilot() {
        doReturn(Optional.of(run(new ExecutionOptions("copilot", "claude-opus-5.5")))).when(store).get("run-1");

        assertEquals(Optional.of("claude-opus-5.5"), store.selectedCopilotModel("run-1"));
    }

    @Test
    void testSelectedCopilotModel_shouldReturnEmpty_whenRunHasNoCopilotSelection() {
        doReturn(Optional.of(run(new ExecutionOptions("opencode", "openai/gpt-5")))).when(store).get("opencode");
        doReturn(Optional.of(run(null))).when(store).get("none");
        doReturn(Optional.empty()).when(store).get("expired");

        assertEquals(Optional.empty(), store.selectedCopilotModel("opencode"));
        assertEquals(Optional.empty(), store.selectedCopilotModel("none"));
        assertEquals(Optional.empty(), store.selectedCopilotModel("expired"));
    }

    @Test
    void testSelectedCopilotModel_shouldSkipLookup_whenRunIdBlank() {
        assertEquals(Optional.empty(), store.selectedCopilotModel(null));
        assertEquals(Optional.empty(), store.selectedCopilotModel(" "));
        verify(store, never()).get(any(String.class));
    }

    private static AnalysisRun run(final ExecutionOptions execution) {
        return new AnalysisRun("run", "mr", List.of(), "user", "DONE", null, null, null, null, null, 0L, 0L,
                execution);
    }
}
