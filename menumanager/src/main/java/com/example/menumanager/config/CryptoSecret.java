package com.example.menumanager.config;

import java.security.SecureRandom;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The key used to encrypt branch passwords so the owner can reveal them.
 *
 * <p>It must come from the APP_CRYPTO_SECRET environment variable. There is
 * deliberately no default in the code or config files: a default checked into
 * a public repository would let anyone decrypt the stored passwords. When the
 * variable is missing, a random key is used for this run only and a warning
 * is logged; passwords saved during that run cannot be revealed after a
 * restart (sign-in still works, because it uses the separate hash).
 */
@Component
public class CryptoSecret {

    private static final Logger log = LoggerFactory.getLogger(CryptoSecret.class);

    private final String value;

    public CryptoSecret(@Value("${app.crypto.secret:}") String configured) {
        if (configured == null || configured.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.value = Base64.getEncoder().encodeToString(random);
            log.warn("APP_CRYPTO_SECRET is not set. Using a temporary key for this run; "
                    + "set APP_CRYPTO_SECRET so saved branch passwords can be revealed after a restart.");
        } else {
            this.value = configured;
        }
    }

    public String value() {
        return value;
    }
}
