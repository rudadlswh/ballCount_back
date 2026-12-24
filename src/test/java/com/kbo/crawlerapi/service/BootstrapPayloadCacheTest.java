package com.kbo.crawlerapi.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class BootstrapPayloadCacheTest {

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> stadium = new AtomicReference<>("v1");
    private final MutableClock clock = new MutableClock();

    @Test
    void reusesPayloadWithinTtlAndRefreshesAfterIt() {
        BootstrapPayloadCache cache = cache(Duration.ofSeconds(2));

        BootstrapPayloadCache.Payload first = cache.get();
        clock.advance(Duration.ofMillis(1999));
        assertThat(cache.get()).isSameAs(first);
        assertThat(calls).hasValue(1);

        stadium.set("v2");
        clock.advance(Duration.ofMillis(1));
        BootstrapPayloadCache.Payload refreshed = cache.get();
        assertThat(calls).hasValue(2);
        assertThat(refreshed.etag()).isNotEqualTo(first.etag());
        assertThat(new String(refreshed.body())).contains("v2");
    }

    @Test
    void sameContentKeepsSameEtagAcrossRefreshes() {
        BootstrapPayloadCache cache = cache(Duration.ofSeconds(1));
        String etag = cache.get().etag();
        clock.advance(Duration.ofSeconds(5));
        assertThat(cache.get().etag()).isEqualTo(etag).startsWith("W/\"");
        assertThat(calls).hasValue(2);
    }

    @Test
    void zeroTtlRecomputesEveryTime() {
        BootstrapPayloadCache cache = cache(Duration.ZERO);
        cache.get();
        cache.get();
        assertThat(calls).hasValue(2);
    }

    @Test
    void concurrentRequestsShareOneComputation() throws Exception {
        BootstrapPayloadCache cache = cache(Duration.ofSeconds(2));
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(threads);
        try {
            var futures = java.util.stream.IntStream.range(0, threads)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return cache.get();
                    }))
                    .toList();
            start.countDown();
            for (var future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }
        assertThat(calls).hasValue(1);
    }

    private BootstrapPayloadCache cache(Duration ttl) {
        CompatibilityBootstrapService service = new CompatibilityBootstrapService(null, null, null, null) {
            @Override
            public CompatibilityBootstrapResponse getBootstrap() {
                calls.incrementAndGet();
                try {
                    Thread.sleep(20);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                return new CompatibilityBootstrapResponse(List.of(), List.of(), List.of(), stadium.get());
            }
        };
        return new BootstrapPayloadCache(service, new ObjectMapper(), clock, ttl);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-04-10T03:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
