package com.loctell.businessledger.server.organizations.invitations;

public class InvitationException extends RuntimeException {

    public InvitationException() {
        super("Invitation failed");
    }

    public static InvitationException failed() {
        return new InvitationException();
    }
}