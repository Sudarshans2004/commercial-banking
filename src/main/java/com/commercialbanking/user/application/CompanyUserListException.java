package com.commercialbanking.user.application;

public class CompanyUserListException extends RuntimeException {
    private final int status;
    private final String code;

    public CompanyUserListException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() { return status; }
    public String getCode() { return code; }

    public static CompanyUserListException malformed() {
        return new CompanyUserListException(400, "REQUEST_MALFORMED", "Invalid list parameters or cursor.");
    }

    public static CompanyUserListException unavailable() {
        return new CompanyUserListException(503, "DEPENDENCY_UNAVAILABLE", "Company authorization is unavailable.");
    }
}
