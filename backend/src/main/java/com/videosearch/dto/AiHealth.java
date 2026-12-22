package com.videosearch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** GET /health of the AI service, e.g. model "hf-hub:timm/ViT-B-16-SigLIP2", 768, "cpu". */
public record AiHealth(
        String status,
        String model,
        String device,
        @JsonProperty("embed_dim") int embedDim,
        @JsonProperty("model_loaded") boolean modelLoaded) {
}
