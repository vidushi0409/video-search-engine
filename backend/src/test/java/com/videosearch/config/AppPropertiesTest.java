package com.videosearch.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.context.annotation.Configuration;

/**
 * Checks that the app.* settings load into AppProperties and that bad values stop the start.
 * Uses a tiny Spring context with only the settings, so no database is needed.
 */
class AppPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(AppProperties.class)
    static class OnlyProperties {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(OnlyProperties.class)
            .withPropertyValues(
                    "app.storage-dir=../storage",
                    "app.ai-service-url=http://127.0.0.1:8000",
                    "app.embedding-model=hf-hub:timm/ViT-B-16-SigLIP2",
                    "app.chunk-seconds=60",
                    "app.max-upload-bytes=1073741824",
                    "app.search.min-text-score=0.0",
                    "app.search.min-image-score=0.0",
                    "app.search.clip-margin=0.03",
                    "app.search.clip-gap-seconds=3",
                    "app.search.clip-max-seconds=30",
                    "app.jwt.secret=",
                    "app.jwt.expiry-minutes=120",
                    "app.jwt.cookie-secure=false");

    @Test
    void settingsAreLoadedIntoTypedFields() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            AppProperties app = context.getBean(AppProperties.class);
            assertThat(app.chunkSeconds()).isEqualTo(60);
            assertThat(app.aiServiceUrl()).isEqualTo("http://127.0.0.1:8000");
            assertThat(app.embeddingModel()).isEqualTo("hf-hub:timm/ViT-B-16-SigLIP2");
            assertThat(app.maxUploadBytes()).isEqualTo(1L << 30);
            assertThat(app.search().clipMargin()).isEqualTo(0.03);
            assertThat(app.search().clipMaxSeconds()).isEqualTo(30.0);
            assertThat(app.jwt().expiryMinutes()).isEqualTo(120);
            assertThat(app.jwt().cookieSecure()).isFalse();
        });
    }

    @Test
    void aChunkLengthOfZeroStopsTheStart() {
        runner.withPropertyValues("app.chunk-seconds=0")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("chunkSeconds"));
    }

    @Test
    void aMissingAiServiceUrlStopsTheStart() {
        runner.withPropertyValues("app.ai-service-url=")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("aiServiceUrl"));
    }

    @Test
    void aMissingEmbeddingModelStopsTheStart() {
        runner.withPropertyValues("app.embedding-model=")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("embeddingModel"));
    }

    @Test
    void aChunkLongerThanTheAiServiceAcceptsStopsTheStart() {
        runner.withPropertyValues("app.chunk-seconds=120")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("chunkSeconds"));
    }

    @Test
    void aScoreOutsideMinusOneToOneStopsTheStart() {
        runner.withPropertyValues("app.search.min-text-score=1.5")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasStackTraceContaining("minTextScore"));
    }
}
