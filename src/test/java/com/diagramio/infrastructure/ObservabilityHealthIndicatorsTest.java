package com.diagramio.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.diagramio.infrastructure.cache.CaffeineDiagramReadCache;
import com.diagramio.infrastructure.storage.BlobStorageProperties;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.health.contributor.Status;

class ObservabilityHealthIndicatorsTest {

    @TempDir
    Path tempDir;

    @Test
    void blobStorageIsUpWhenDirectoryExistsAndIsWritable() {
        BlobStorageProperties properties = new BlobStorageProperties();
        properties.setBlobDir(tempDir.toString());

        BlobStorageHealthIndicator indicator = new BlobStorageHealthIndicator(properties);

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void blobStorageIsDownWhenDirectoryDoesNotExist() {
        BlobStorageProperties properties = new BlobStorageProperties();
        properties.setBlobDir(tempDir.resolve("missing").toString());

        BlobStorageHealthIndicator indicator = new BlobStorageHealthIndicator(properties);

        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
    }

    @Test
    void diagramCacheIsUpAndReportsSafeStatistics() {
        DiagramCacheHealthIndicator indicator =
                new DiagramCacheHealthIndicator(new CaffeineDiagramReadCache());

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
        assertThat(indicator.health().getDetails())
                .containsKeys("entries", "hitRatio");
    }
}
