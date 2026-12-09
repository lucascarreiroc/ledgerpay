package dev.ledgerpay.infrastructure.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import org.springframework.data.domain.Persistable;

/** An RSA key pair used to sign access tokens. The private key is stored encrypted (see {@link KeyEncryptor}). */
@Entity
@Table(name = "signing_keys")
public class SigningKey implements Persistable<String> {

    @Id
    private String kid;

    /** X.509 (SubjectPublicKeyInfo) DER, base64. */
    @Column(name = "public_key", nullable = false, columnDefinition = "TEXT")
    private String publicKey;

    /** PKCS#8 DER encrypted with AES-GCM, base64. */
    @Column(name = "private_key_encrypted", nullable = false, columnDefinition = "TEXT")
    private String privateKeyEncrypted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * Always inserted, never merged: if another instance already created this kid, the insert must fail on
     * the primary key instead of silently overwriting that instance's key pair.
     */
    @Transient
    private boolean isNew = true;

    protected SigningKey() {
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public String getId() {
        return kid;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public SigningKey(String kid, String publicKey, String privateKeyEncrypted, Instant createdAt) {
        this.kid = kid;
        this.publicKey = publicKey;
        this.privateKeyEncrypted = privateKeyEncrypted;
        this.createdAt = createdAt;
    }

    public String getKid() { return kid; }
    public String getPublicKey() { return publicKey; }
    public String getPrivateKeyEncrypted() { return privateKeyEncrypted; }
    public Instant getCreatedAt() { return createdAt; }
}
