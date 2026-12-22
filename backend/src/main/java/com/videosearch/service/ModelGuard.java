package com.videosearch.service;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.AiHealth;
import com.videosearch.dto.NewFrame;
import com.videosearch.exception.AiServiceException;
import org.springframework.stereotype.Component;

/**
 * Stops work if the AI service runs another model than the one the frames table holds:
 * embeddings of two models cannot be compared, even when both have 768 numbers (B/16 and
 * B/32 do). Used before every processed chunk and before every search.
 */
@Component
public class ModelGuard {

    private final AiServiceClient ai;
    private final String expected;

    public ModelGuard(AiServiceClient ai, AppProperties props) {
        this.ai = ai;
        this.expected = props.embeddingModel();
    }

    public void check() {
        AiHealth health = ai.health();
        if (!expected.equals(health.model())) {
            throw new AiServiceException("The AI service uses model " + health.model()
                    + ", but this database holds embeddings from " + expected
                    + ". Embeddings of two models cannot be mixed: start the AI service with "
                    + expected + ", or change app.embedding-model and process every video again.");
        }
        if (health.embedDim() != NewFrame.EMBEDDING_DIMENSIONS) {
            throw new AiServiceException("The AI service makes embeddings of " + health.embedDim()
                    + " numbers; the database expects " + NewFrame.EMBEDDING_DIMENSIONS + ".");
        }
    }
}
