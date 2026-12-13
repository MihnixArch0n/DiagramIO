package com.diagramio.config;

import com.diagramio.domain.exception.NotFoundException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.diagramio.domain.exception.NotFoundException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;

class ExportCircuitBreakerConfigTest {

    private final ExportCircuitBreakerConfig config =
            new ExportCircuitBreakerConfig();

    @Test
    void startsInClosedState() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void opensWhenFailureRateReachesThreshold() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        recordFiveCallsWithThreeFailures(breaker);

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(
                () -> breaker.executeRunnable(() -> {})
        ).isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void returnsToClosedAfterSuccessfulHalfOpenCalls() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        recordFiveCallsWithThreeFailures(breaker);

        breaker.transitionToHalfOpenState();

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.HALF_OPEN);

        for (int i = 0; i < 3; i++) {
            breaker.executeRunnable(() -> {});
        }

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void ignoresDomainExceptionsWithoutOpeningCircuitBreaker() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        // Business exceptions must not count as infrastructure failures.
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(
                    () -> breaker.executeRunnable(() -> {
                        throw new NotFoundException(
                                "Diagram not found"
                        );
                    })
            ).isInstanceOf(NotFoundException.class);
        }

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);

        assertThat(breaker.getMetrics().getNumberOfFailedCalls())
                .isZero();
    }

    @Test
    void returnsToOpenWhenHalfOpenCallsFail() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        recordFiveCallsWithThreeFailures(breaker);

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        // Simulate expiration of the OPEN state.
        breaker.transitionToHalfOpenState();

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.HALF_OPEN);

        // First trial succeeds.
        breaker.executeRunnable(() -> {});

        // Second trial fails.
        assertThatThrownBy(
                () -> breaker.executeRunnable(() -> {
                    throw new IllegalStateException(
                            "Simulated database failure"
                    );
                })
        ).isInstanceOf(IllegalStateException.class);

        // Third trial fails: failure rate is 2/3, so reopen.
        assertThatThrownBy(
                () -> breaker.executeRunnable(() -> {
                    throw new IllegalStateException(
                            "Simulated database failure"
                    );
                })
        ).isInstanceOf(IllegalStateException.class);

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(
                () -> breaker.executeRunnable(() -> {})
        ).isInstanceOf(CallNotPermittedException.class);
    }

    @Test
    void ignoresDomainExceptionsForFailureRate() {
        CircuitBreaker breaker =
                config.exportReadCircuitBreaker();

        assertThatThrownBy(
                () -> breaker.executeRunnable(() -> {
                    throw new NotFoundException("Diagram not found");
                })
        ).isInstanceOf(NotFoundException.class);

        assertThat(breaker.getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);

        assertThat(breaker.getMetrics().getNumberOfFailedCalls())
                .isZero();
    }

    private static void recordFiveCallsWithThreeFailures(
            CircuitBreaker breaker) {

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(
                    () -> breaker.executeRunnable(() -> {
                        throw new IllegalStateException(
                                "Simulated export read failure"
                        );
                    })
            ).isInstanceOf(IllegalStateException.class);
        }

        for (int i = 0; i < 2; i++) {
            breaker.executeRunnable(() -> {});
        }
    }
}
