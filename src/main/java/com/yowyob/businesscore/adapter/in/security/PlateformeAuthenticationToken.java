package com.yowyob.businesscore.adapter.in.security;

import com.yowyob.businesscore.application.context.BusinessContext;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

/**
 * Appel de la plateforme maîtresse (Business Book), authentifié par la clé partagée entre les deux serveurs.
 * C'est le type du jeton qui ouvre {@code /v1/platform/**} : ni un JWT ni une clé API n'y donnent accès.
 */
public class PlateformeAuthenticationToken extends AbstractAuthenticationToken {

    private final BusinessContext contexte;

    public PlateformeAuthenticationToken(BusinessContext contexte) {
        super(AuthorityUtils.NO_AUTHORITIES);
        this.contexte = contexte;
        super.setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return contexte;
    }
}
