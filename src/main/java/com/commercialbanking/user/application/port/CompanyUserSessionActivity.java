package com.commercialbanking.user.application.port;

/**
 * Records qualifying session activity associated with
 * company user administration commands.
 *
 * The caller must establish business authorization and
 * confirm that the operation qualifies as user activity.
 */
public interface CompanyUserSessionActivity {

    /**
     * Records activity for an authorized creation command.
     *
     * When session integration is enabled, an inactive
     * or unverifiable session must cause the command to fail.
     */
    void recordCreationActivity();
}