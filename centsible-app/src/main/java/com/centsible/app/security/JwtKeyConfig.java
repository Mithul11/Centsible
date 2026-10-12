package com.centsible.app.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

/** RS256 signing keys and the JWT encoder/decoder built from them. */
@Configuration
@EnableConfigurationProperties(TokenProperties.class)
public class JwtKeyConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtKeyConfig.class);

    @Bean
    public KeyPair jwtSigningKeyPair(TokenProperties properties, ResourceLoader resourceLoader) {
        boolean hasPrivate = StringUtils.hasText(properties.privateKeyLocation());
        boolean hasPublic = StringUtils.hasText(properties.publicKeyLocation());
        if (hasPrivate != hasPublic) {
            throw new IllegalStateException(
                    "Set both JWT_PRIVATE_KEY_LOCATION and JWT_PUBLIC_KEY_LOCATION, or neither.");
        }
        if (hasPrivate) {
            RSAPrivateKey privateKey = readKey(resourceLoader, properties.privateKeyLocation(), true);
            RSAPublicKey publicKey = readKey(resourceLoader, properties.publicKeyLocation(), false);
            return new KeyPair(publicKey, privateKey);
        }
        if (!properties.allowEphemeralKey()) {
            throw new IllegalStateException(
                    "JWT signing keys are not configured. Set JWT_PRIVATE_KEY_LOCATION and JWT_PUBLIC_KEY_LOCATION.");
        }
        log.warn("No JWT signing key configured; generating an ephemeral key. Tokens will not survive a restart.");
        return generateRsaKeyPair();
    }

    @Bean
    public JwtEncoder jwtEncoder(KeyPair jwtSigningKeyPair) throws JOSEException {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) jwtSigningKeyPair.getPublic())
                .privateKey(jwtSigningKeyPair.getPrivate())
                .keyIDFromThumbprint()
                .build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
    }

    @Bean
    public JwtDecoder jwtDecoder(KeyPair jwtSigningKeyPair, TokenProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withPublicKey((RSAPublicKey) jwtSigningKeyPair.getPublic())
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.issuer()));
        return decoder;
    }

    @SuppressWarnings("unchecked")
    private static <K> K readKey(ResourceLoader resourceLoader, String location, boolean isPrivate) {
        try (InputStream in = resourceLoader.getResource(location).getInputStream()) {
            return (K) (isPrivate ? RsaKeyConverters.pkcs8().convert(in) : RsaKeyConverters.x509().convert(in));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read JWT key from " + location, e);
        }
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA is not available", e);
        }
    }
}
