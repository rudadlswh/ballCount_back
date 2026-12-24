package com.kbo.crawlerapi.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.kbo.crawlerapi.api.dto.CompatibilityBootstrapResponse;
import com.kbo.crawlerapi.service.BootstrapPayloadCache;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.WebRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;

@RestController
public class CompatibilityBootstrapController {

    private final BootstrapPayloadCache bootstrapPayloadCache;

    public CompatibilityBootstrapController(BootstrapPayloadCache bootstrapPayloadCache) {
        this.bootstrapPayloadCache = bootstrapPayloadCache;
    }

    @GetMapping("/v1/bootstrap")
    @Operation(
            summary = "iOS 호환성 부트스트랩 데이터 조회",
            description = "현재 iOS 앱에서 사용하는 호환성 부트스트랩 데이터를 반환합니다."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "호환성 부트스트랩 데이터. 같은 데이터에는 같은 ETag를 내려줍니다.",
                    content = @Content(schema = @Schema(implementation = CompatibilityBootstrapResponse.class))
            ),
            @ApiResponse(responseCode = "304", description = "If-None-Match와 ETag가 같아 본문 없이 응답")
    })
    public ResponseEntity<byte[]> getBootstrap(WebRequest request) {
        BootstrapPayloadCache.Payload payload = bootstrapPayloadCache.get();
        // 앱은 저장한 ETag를 If-None-Match로 보내고 304를 처리합니다.
        if (request.checkNotModified(payload.etag())) {
            return null;
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .eTag(payload.etag())
                .varyBy(HttpHeaders.ACCEPT_ENCODING)
                .contentType(MediaType.APPLICATION_JSON);
        // 약 770KB인 응답이라 미리 압축해 둔 본문을 내려줍니다. 다른 API에는 압축을 켜지 않습니다.
        if (acceptsGzip(request.getHeader(HttpHeaders.ACCEPT_ENCODING))) {
            return response.header(HttpHeaders.CONTENT_ENCODING, "gzip").body(payload.gzipBody());
        }
        return response.body(payload.body());
    }

    static boolean acceptsGzip(String acceptEncoding) {
        if (acceptEncoding == null) {
            return false;
        }
        for (String part : acceptEncoding.split(",")) {
            String[] tokens = part.trim().split(";");
            if (!"gzip".equalsIgnoreCase(tokens[0].trim())) {
                continue;
            }
            for (int i = 1; i < tokens.length; i++) {
                String parameter = tokens[i].trim().replace(" ", "");
                if (parameter.matches("(?i)q=0(\\.0{0,3})?")) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }
}
