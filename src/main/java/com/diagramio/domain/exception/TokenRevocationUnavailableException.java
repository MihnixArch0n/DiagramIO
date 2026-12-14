package com.diagramio.domain.exception;

public final class TokenRevocationUnavailableException extends DomainException {
    public TokenRevocationUnavailableException() {
        super("Access token revocation storage unavailable");
    }
}