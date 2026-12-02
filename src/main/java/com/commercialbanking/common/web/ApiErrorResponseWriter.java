
package com.commercialbanking.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class ApiErrorResponseWriter {

    private final JsonMapper jsonMapper;

    public ApiErrorResponseWriter(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public void write(
            HttpServletRequest request,
            HttpServletResponse response,
            ApiErrorCode errorCode) throws IOException {

        if (response.isCommitted()) {
            return;
        }

        String correlationId = resolveCorrelationId(request);

        ApiErrorResponse errorResponse =
                ApiErrorResponse.of(errorCode, correlationId);

        response.setStatus(errorCode.getStatus().value());

        response.setContentType(
                MediaType.APPLICATION_JSON_VALUE
        );

        response.setCharacterEncoding(
                StandardCharsets.UTF_8.name()
        );

        response.setHeader(
                CorrelationIdFilter.HEADER_NAME,
                correlationId
        );

        response.setHeader(
                HttpHeaders.CACHE_CONTROL,
                "no-store"
        );

        jsonMapper.writeValue(
                response.getOutputStream(),
                errorResponse
        );
    }

    private String resolveCorrelationId(
            HttpServletRequest request) {

        Object attribute = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        if (attribute instanceof String correlationId
                && !correlationId.isBlank()) {

            return correlationId;
        }

        String correlationId =
                UUID.randomUUID().toString();

        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                correlationId
        );

        return correlationId;
    }
}
