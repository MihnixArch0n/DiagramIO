package com.diagramio.domain.auth;

public interface AccessTokenDenylist {
    boolean isRevoked(AccessToken token);

    void revoke(AccessToken token);
}