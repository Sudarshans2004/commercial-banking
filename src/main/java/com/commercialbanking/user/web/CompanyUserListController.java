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

@RestController
@RequestMapping("/api/v1/company/users")
public class CompanyUserListController {
    private static final String CORRELATION_ATTRIBUTE = CompanyUserListController.class.getName() + ".correlation";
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

    // Local list response metadata, to be replaced by the shared correlation contract.
    static String correlationId(HttpServletRequest request) {
        Object existing = request.getAttribute(CORRELATION_ATTRIBUTE);
        if (existing instanceof String value) {
            return value;
        }
        String value = UUID.randomUUID().toString();
        request.setAttribute(CORRELATION_ATTRIBUTE, value);
        return value;
    }

    public record Response(List<CompanyUserSummary> data, Meta meta, Page page) {}
    public record Meta(String correlationId) {}
    public record Page(String nextCursor, int pageSize) {}
}
