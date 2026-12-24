package com.kbo.crawlerapi.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapGameDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapNotificationDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapResponse;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapRunnerStateDto;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapTeamDto;
import com.kbo.crawlerapi.service.BootstrapPayloadCache;
import com.kbo.crawlerapi.service.CompatibilityBootstrapService;

class CompatibilityBootstrapControllerWebMvcTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        var objectMapper = Jackson2ObjectMapperBuilder.json()
                .modules(new JavaTimeModule())
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
        var cache = new BootstrapPayloadCache(new StubCompatibilityBootstrapService(), objectMapper,
                java.time.Clock.systemUTC(), java.time.Duration.ZERO);
        CompatibilityBootstrapController controller = new CompatibilityBootstrapController(cache);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(
                        new org.springframework.http.converter.ByteArrayHttpMessageConverter(),
                        new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    @Test
    void getBootstrapReturnsIosCompatibleSnakeCasePayload() throws Exception {
        UUID gameId = UUID.fromString("0aedcdb0-e727-42c9-a7e5-e3c3bad99392");

        mockMvc.perform(get("/v1/bootstrap"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teams.length()").value(1))
                .andExpect(jsonPath("$.teams[0].short_name").value("LG"))
                .andExpect(jsonPath("$.teams[0].english_name").value("LG Twins"))
                .andExpect(jsonPath("$.games.length()").value(1))
                .andExpect(jsonPath("$.games[0].id").value(gameId.toString()))
                .andExpect(jsonPath("$.games[0].provider_game_id").value("20260410LGSS0"))
                .andExpect(jsonPath("$.games[0].scheduled_start").value("2026-04-10T18:30:00+09:00"))
                .andExpect(jsonPath("$.games[0].away_team_id").value("ssg"))
                .andExpect(jsonPath("$.games[0].home_team_id").value("lg"))
                .andExpect(jsonPath("$.games[0].status_code").value("LIVE"))
                .andExpect(jsonPath("$.games[0].season_classification").value("regular_season"))
                .andExpect(jsonPath("$.games[0].bases.first").value(true))
                .andExpect(jsonPath("$.notifications.length()").value(0))
                .andExpect(jsonPath("$.settings").doesNotExist());
    }

    @Test
    void getBootstrapReturnsNotModifiedForMatchingEtag() throws Exception {
        String etag = mockMvc.perform(get("/v1/bootstrap"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", org.hamcrest.Matchers.startsWith("W/\"")))
                .andReturn().getResponse().getHeader("ETag");

        mockMvc.perform(get("/v1/bootstrap").header("If-None-Match", etag))
                .andExpect(status().isNotModified())
                .andExpect(content().bytes(new byte[0]));
        mockMvc.perform(get("/v1/bootstrap").header("If-None-Match", "W/\"stale\""))
                .andExpect(status().isOk());
    }

    @Test
    void getBootstrapServesPrecompressedBodyOnlyWhenClientAcceptsGzip() throws Exception {
        byte[] plain = mockMvc.perform(get("/v1/bootstrap"))
                .andExpect(header().doesNotExist("Content-Encoding"))
                .andExpect(header().string("Vary", "Accept-Encoding"))
                .andReturn().getResponse().getContentAsByteArray();
        byte[] compressed = mockMvc.perform(get("/v1/bootstrap").header("Accept-Encoding", "gzip, deflate, br"))
                .andExpect(header().string("Content-Encoding", "gzip"))
                .andReturn().getResponse().getContentAsByteArray();
        try (var input = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(compressed))) {
            org.assertj.core.api.Assertions.assertThat(input.readAllBytes()).isEqualTo(plain);
        }
        mockMvc.perform(get("/v1/bootstrap").header("Accept-Encoding", "gzip;q=0, identity"))
                .andExpect(header().doesNotExist("Content-Encoding"));
    }

    @Test
    void acceptsGzipParsesQualityValues() {
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip("gzip")).isTrue();
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip("br, GZIP;q=0.5")).isTrue();
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip("gzip;q=0")).isFalse();
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip("gzip; q=0.000")).isFalse();
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip("deflate")).isFalse();
        org.assertj.core.api.Assertions.assertThat(CompatibilityBootstrapController.acceptsGzip(null)).isFalse();
    }

    private static final class StubCompatibilityBootstrapService extends CompatibilityBootstrapService {

        private StubCompatibilityBootstrapService() {
            super(null, null, null, null);
        }

        @Override
        public CompatibilityBootstrapResponse getBootstrap() {
            return new CompatibilityBootstrapResponse(
                    List.of(new CompatibilityBootstrapTeamDto(
                            "lg",
                            "LG 트윈스",
                            "LG",
                            "LG Twins",
                            "LG",
                            null
                    )),
                    List.of(new CompatibilityBootstrapGameDto(
                            UUID.fromString("0aedcdb0-e727-42c9-a7e5-e3c3bad99392"),
                            "20260410LGSS0",
                            OffsetDateTime.of(2026, 4, 10, 18, 30, 0, 0, ZoneOffset.ofHours(9)),
                            "잠실",
                            "ssg",
                            "lg",
                            3,
                            4,
                            "LIVE",
                            "LIVE",
                            "regular_season",
                            "8회초",
                            new CompatibilityBootstrapRunnerStateDto(true, false, true),
                            1,
                            null,
                            List.of(),
                            null, 0)),
                    List.<CompatibilityBootstrapNotificationDto>of(),
                    null
            );
        }
    }
}
