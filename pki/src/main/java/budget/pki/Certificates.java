/*
 * Copyright 2026 Ariel Weisberg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package budget.pki;

import java.math.BigInteger;
import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.CertIOException;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/**
 * Issues the certificates of 06 §1. Uses the JDK's providers for keys and signatures; BouncyCastle only
 * builds the certificate structure, so no provider is registered globally.
 */
public final class Certificates {
    public static final Period CA_LIFETIME = Period.ofYears(100);
    public static final Period SERVER_LIFETIME = Period.ofDays(825);
    public static final Period CLIENT_LIFETIME = Period.ofYears(100);
    public static final String CA_NAME = "Budget Private CA";
    public static final String SERVER_NAME = "budget-core";

    /** A key and its certificate. */
    public record Issued(PrivateKey key, X509Certificate cert) {}

    private final Clock clock;
    private final SecureRandom random;

    public Certificates(Clock clock, SecureRandom random) {
        this.clock = clock;
        this.random = random;
    }

    public Issued ca() throws GeneralSecurityException, PkiException {
        KeyPair pair = keyPair();
        X500Name subject = cn(CA_NAME);
        X509v3CertificateBuilder builder = builder(subject, subject, pair, CA_LIFETIME, null);
        try {
            JcaX509ExtensionUtils utils = new JcaX509ExtensionUtils();
            builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(0))
                    .addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign))
                    .addExtension(Extension.subjectKeyIdentifier, false,
                            utils.createSubjectKeyIdentifier(pair.getPublic()));
        } catch (CertIOException e) {
            throw new GeneralSecurityException(e);
        }
        return sign(builder, pair, pair.getPrivate());
    }

    public Issued server(Issued ca, List<String> names, List<InetAddress> ips)
            throws GeneralSecurityException, PkiException {
        List<GeneralName> alt = new ArrayList<>();
        names.forEach(n -> alt.add(new GeneralName(GeneralName.dNSName, n)));
        ips.forEach(ip -> alt.add(new GeneralName(GeneralName.iPAddress, ip.getHostAddress())));
        return leaf(ca, SERVER_NAME, SERVER_LIFETIME, KeyPurposeId.id_kp_serverAuth,
                new GeneralNames(alt.toArray(GeneralName[]::new)));
    }

    public Issued client(Issued ca, String name) throws GeneralSecurityException, PkiException {
        return leaf(ca, name, CLIENT_LIFETIME, KeyPurposeId.id_kp_clientAuth, null);
    }

    private Issued leaf(Issued ca, String name, Period lifetime, KeyPurposeId purpose, GeneralNames alt)
            throws GeneralSecurityException, PkiException {
        KeyPair pair = keyPair();
        X500Name issuer = X500Name.getInstance(ca.cert().getSubjectX500Principal().getEncoded());
        X509v3CertificateBuilder builder = builder(issuer, cn(name), pair, lifetime, ca.cert());
        try {
            JcaX509ExtensionUtils utils = new JcaX509ExtensionUtils();
            builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(false))
                    .addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature))
                    .addExtension(Extension.extendedKeyUsage, false, new ExtendedKeyUsage(purpose))
                    .addExtension(Extension.authorityKeyIdentifier, false,
                            utils.createAuthorityKeyIdentifier(ca.cert().getPublicKey()))
                    .addExtension(Extension.subjectKeyIdentifier, false,
                            utils.createSubjectKeyIdentifier(pair.getPublic()));
            if (alt != null) {
                builder.addExtension(Extension.subjectAlternativeName, false, alt);
            }
        } catch (CertIOException e) {
            throw new GeneralSecurityException(e);
        }
        return sign(builder, pair, ca.key());
    }

    private X509v3CertificateBuilder builder(
            X500Name issuer, X500Name subject, KeyPair pair, Period lifetime, X509Certificate ca)
            throws PkiException {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant notBefore = now.minus(1, ChronoUnit.HOURS);
        Instant notAfter = notBefore.atZone(ZoneOffset.UTC).plus(lifetime).toInstant();
        if (ca != null) {
            Instant caEnd = ca.getNotAfter().toInstant();
            if (!caEnd.isAfter(now)) {
                throw new PkiException("the CA expired on " + caEnd + "; make a new CA");
            }
            if (notAfter.isAfter(caEnd)) {
                notAfter = caEnd;
            }
        }
        return new JcaX509v3CertificateBuilder(
                issuer, serial(), Date.from(notBefore), Date.from(notAfter), subject, pair.getPublic());
    }

    private Issued sign(X509v3CertificateBuilder builder, KeyPair pair, PrivateKey signer)
            throws GeneralSecurityException {
        try {
            var contentSigner = new JcaContentSignerBuilder("SHA256withECDSA").setSecureRandom(random).build(signer);
            return new Issued(pair.getPrivate(), new JcaX509CertificateConverter().getCertificate(builder.build(contentSigner)));
        } catch (OperatorCreationException e) {
            throw new GeneralSecurityException(e);
        }
    }

    private KeyPair keyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), random);
        return generator.generateKeyPair();
    }

    /** 128 random bits with the top one set, so every serial is positive and exactly 128 bits long. */
    private BigInteger serial() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        bytes[0] |= (byte) 0x80;
        return new BigInteger(1, bytes);
    }

    private static X500Name cn(String name) {
        return new X500Name("CN=" + name);
    }
}
