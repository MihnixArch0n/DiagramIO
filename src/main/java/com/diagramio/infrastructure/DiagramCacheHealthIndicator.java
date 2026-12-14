package com.diagramio.infrastructure;

import com.diagramio.infrastructure.cache.CaffeineDiagramReadCache;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Reports that the in-process Caffeine read cache is reachable and exposes safe runtime stats. */
@Component("diagramCache")
public class DiagramCacheHealthIndicator implements HealthIndicator {

    private final CaffeineDiagramReadCache cache;

    public DiagramCacheHealthIndicator(CaffeineDiagramReadCache cache) {
        this.cache = cache;
    }

    @Override
    public Health health() {
        try {
            return Health.up()
                    .withDetail("entries", cache.estimatedSize())
                    .withDetail("hitRatio", cache.hitRate())
                    .build();
        } catch (RuntimeException exception) {
            return Health.down()
                    .withDetail("reason", "Cache statistics are unavailable")
                    .build();
        }
    }
}
