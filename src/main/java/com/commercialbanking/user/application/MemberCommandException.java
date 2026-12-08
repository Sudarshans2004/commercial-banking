package com.commercialbanking.user.application;

public class MemberCommandException extends RuntimeException {

    private final int status;
    private final String code;

    public MemberCommandException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() { return status; }
    public String getCode() { return code; }

    public static MemberCommandException unavailable() {
        return new MemberCommandException(503, "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable.");
    }

    public static MemberCommandException notFound() {
        return new MemberCommandException(404, "RESOURCE_NOT_FOUND",
                "Member was not found.");
    }

    public static MemberCommandException invalid() {
        return new MemberCommandException(422, "VALIDATION_FAILED",
                "Invalid member fields.");
    }
}