package com.phonepe.arnold.core.storage.aerospike;

import com.aerospike.client.IAerospikeClient;
import com.aerospike.client.policy.RecordExistsAction;
import com.aerospike.client.policy.WritePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.livetheoogway.crudstore.aerospike.AerospikeStore;
import com.livetheoogway.crudstore.aerospike.DefaultErrorHandler;
import com.livetheoogway.crudstore.aerospike.NamespaceSet;
import com.phonepe.arnold.core.guice.bindings.AerospikeSets;
import com.phonepe.arnold.core.model.review.CommentAssessmentRecord;

import javax.inject.Inject;
import javax.inject.Singleton;

@Singleton
public class AerospikeCommentAssessmentStore extends AerospikeStore<CommentAssessmentRecord> {

    private final WritePolicy replacePolicy;

    @Inject
    public AerospikeCommentAssessmentStore(final IAerospikeClient client,
                                           final @AerospikeSets.Review NamespaceSet namespaceSet,
                                           final ObjectMapper mapper) {
        super(client, namespaceSet, mapper, CommentAssessmentRecord.class, new DefaultErrorHandler<>());
        this.replacePolicy = new WritePolicy(createPolicy);
        this.replacePolicy.recordExistsAction = RecordExistsAction.REPLACE;
    }

    public void upsert(final CommentAssessmentRecord record) {
        write(record.id(), () -> recordDetails(record, null), replacePolicy, errorHandler);
    }

    @Override
    protected int expiration(final CommentAssessmentRecord item) {
        return AerospikeSmartDiffStore.RETENTION_SECONDS;
    }
}
