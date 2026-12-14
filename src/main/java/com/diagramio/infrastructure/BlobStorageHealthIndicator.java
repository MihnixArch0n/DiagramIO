package com.diagramio.infrastructure;

import com.diagramio.infrastructure.storage.BlobStorageProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Reports whether the configured blob directory is present and accessible. */
@Component("blobStorage")
public class BlobStorageHealthIndicator implements HealthIndicator {

    private final BlobStorageProperties properties;

    public BlobStorageHealthIndicator(BlobStorageProperties properties) {
        this.properties = properties;
    }

    @Override
    public Health health() {
        Path root = Path.of(properties.getBlobDir()).toAbsolutePath().normalize();
        boolean exists = Files.isDirectory(root);
        boolean readable = exists && Files.isReadable(root);
        boolean writable = exists && Files.isWritable(root);

        if (exists && readable && writable) {
            return Health.up()
                    .withDetail("readable", true)
                    .withDetail("writable", true)
                    .build();
        }

        return Health.down()
                .withDetail("directoryExists", exists)
                .withDetail("readable", readable)
                .withDetail("writable", writable)
                .build();
    }
}
