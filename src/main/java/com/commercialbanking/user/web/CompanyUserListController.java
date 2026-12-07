package com.commercialbanking.user.web;

import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.CompanyUserSummary;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.commercialbanking.common.web.CorrelationIdFilter;

@RestController
@RequestMapping("/api/v1/company/users")
public class CompanyUserListController {
    private final CompanyUserListService service;

    public CompanyUserListController(CompanyUserListService service) {
        this.service = service;
    }

    @GetMapping
    public Response list(@RequestParam(required = false) String status,
                         @RequestParam(required = false) String search,
                         @RequestParam(defaultValue = "25") int pageSize,
                         @RequestParam(required = false) String cursor,
                         HttpServletRequest request) {
        var result = service.list(status, search, pageSize, cursor);
        return new Response(result.data(), new Meta(correlationId(request)),
                new Page(result.nextCursor(), result.pageSize()));
    }

    /**
     * Resolves the shared correlation identifier established
     * by the application's CorrelationIdFilter.
     */
    static String correlationId(HttpServletRequest request) {

        // Reuse the identifier already generated or validated
        // by the shared infrastructure.
        Object existing = request.getAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME
        );

        if (existing instanceof String value
                && !value.isBlank()) {

            return value;
        }

        // Defensive fallback for standalone controller tests
        // where the shared servlet filter is not registered.
        String value = UUID.randomUUID().toString();

        // Store the generated identifier under the shared
        // attribute so subsequent processing can reuse it.
        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                value
        );

        return value;
    }

    public record Response(List<CompanyUserSummary> data, Meta meta, Page page) {}
    public record Meta(String correlationId) {}
    public record Page(String nextCursor, int pageSize) {}
}
