package com.videosearch.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The "app:" settings from application.yml as one typed, checked object.
 *
 * <p>Spring fills it in at start-up. If a value is missing or out of range (for example
 * chunk-seconds: 0), the application refuses to start and says which setting is wrong,
 * instead of failing later in the middle of a job.
 *
 * <p>embeddingModel: the model whose embeddings this database holds. Processing stops if the AI
 * service reports another one, because embeddings of two models cannot be compared.
 * chunkSeconds: at most 119, because the AI service refuses chunks over 120 s and the last
 * chunk of a video may be up to 1 s longer.
 */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @NotBlank String storageDir,
        @NotBlank String aiServiceUrl,
        @NotBlank String embeddingModel,
        @Min(10) @Max(119) int chunkSeconds,
        @Min(1) long maxUploadBytes,
        @NotNull @Valid Search search,
        @NotNull @Valid Jwt jwt) {

    /** Settings for turning matching frames into clips (DESIGN.md 10.4). */
    public record Search(
            @DecimalMin("-1.0") @DecimalMax("1.0") double minTextScore,
            @DecimalMin("-1.0") @DecimalMax("1.0") double minImageScore,
            @DecimalMin("0.0") double clipMargin,
            @DecimalMin("0.0") double clipGapSeconds,
            @DecimalMin("1.0") double clipMaxSeconds) {
    }

    /** Settings for the login cookie (DESIGN.md 10.5). The secret is checked when login is built. */
    public record Jwt(
            String secret,
            @Min(1) int expiryMinutes,
            boolean cookieSecure) {
    }
}
