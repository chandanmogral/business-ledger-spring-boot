package com.loctell.businessledger.server.identity.password;

import com.loctell.businessledger.server.shared.config.SpringProfilePolicy;

public final class PasswordPolicy {

    public static final String LOCAL_BOOTSTRAP_PASSWORD = "admin123";
    public static final String PLATFORM_REALM = "loctell";
    public static final int MIN_LENGTH = 12;

    private PasswordPolicy() {}

    public static boolean isPlatformRealm(String slug) {
        return slug != null && PLATFORM_REALM.equals(slug.trim().toLowerCase());
    }

    public static boolean rejectsDefaultCredential(String[] activeProfiles, String password) {
        if (!LOCAL_BOOTSTRAP_PASSWORD.equals(password)) {
            return false;
        }
        return SpringProfilePolicy.resolveMode(activeProfiles) != SpringProfilePolicy.Mode.LOCAL_ONLY;
    }

    public static void requireReplacementPassword(String password) {
        if (password == null || password.length() < MIN_LENGTH || password.length() > 200) {
            throw new IllegalArgumentException("Password does not meet the policy");
        }
        if (LOCAL_BOOTSTRAP_PASSWORD.equals(password)) {
            throw new IllegalArgumentException("Password does not meet the policy");
        }
    }
}
