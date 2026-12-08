package com.loctell.businessledger.server.identity.password;

public class PasswordLoginLockedException extends RuntimeException {
    public PasswordLoginLockedException() {
        super("Authentication failed");
    }
}
