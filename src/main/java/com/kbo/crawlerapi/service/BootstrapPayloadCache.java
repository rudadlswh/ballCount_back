package com.kbo.crawlerapi.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.GZIPOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * /v1/bootstrap 응답을 직렬화된 바이트, gzip 바이트, ETag로 짧게 보관합니다.
 * 전 시즌 경기를 담아 크기가 크므로, 동시에 몰린 요청은 한 번만 계산하고 같은 결과를 나눠 씁니다.
 * TTL이 0이면 매 요청 새로 계산합니다.
 */
@Component
public class BootstrapPayloadCache {

    private final CompatibilityBootstrapService bootstrapService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration ttl;
    private final ReentrantLock refreshLock = new ReentrantLock();
    private volatile Payload cached;

    public BootstrapPayloadCache(
            CompatibilityBootstrapService bootstrapService,
            ObjectMapper objectMapper,
            Clock applicationClock,
            @Value("${app.bootstrap.cache-ttl:PT2S}") Duration ttl
    ) {
        this.bootstrapService = bootstrapService;
        this.objectMapper = objectMapper;
        this.clock = applicationClock;
        this.ttl = ttl == null || ttl.isNegative() ? Duration.ZERO : ttl;
    }

    public Payload get() {
        Payload current = cached;
        if (isFresh(current)) {
            return current;
        }
        refreshLock.lock();
        try {
            current = cached;
            if (isFresh(current)) {
                return current;
            }
            Payload refreshed = build();
            if (!ttl.isZero()) {
                cached = refreshed;
            }
            return refreshed;
        } finally {
            refreshLock.unlock();
        }
    }

    private boolean isFresh(Payload payload) {
        return payload != null && clock.instant().isBefore(payload.expiresAt());
    }

    private Payload build() {
        try {
            byte[] body = objectMapper.writeValueAsBytes(bootstrapService.getBootstrap());
            // gzip과 원문이 같은 ETag를 쓰므로 약한 ETag로 둡니다.
            String etag = "W/\"" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body), 0, 16) + "\"";
            return new Payload(body, gzip(body), etag, clock.instant().plus(ttl));
        } catch (JsonProcessingException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Failed to serialize bootstrap response", exception);
        }
    }

    private static byte[] gzip(byte[] body) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(body.length / 8);
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(body);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    /** gzipBody는 캐시를 갱신할 때 한 번만 압축한 본문입니다. */
    public record Payload(byte[] body, byte[] gzipBody, String etag, Instant expiresAt) {
    }
}
