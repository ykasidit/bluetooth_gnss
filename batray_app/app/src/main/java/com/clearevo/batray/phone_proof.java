package com.clearevo.batray;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.clearevo.libbluetooth_gnss_service.Log;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.List;

/** The phone's security chip vouches that this is our app on an unmodified phone (Android Key Attestation, no Google Play):
 *  it signs the relay's question with a fresh key, which is thrown away. Nothing in the answer names the phone. */
final class phone_proof {
    private phone_proof() {
    }

    private static final String STORE = "AndroidKeyStore", ALIAS = "batray_proof";

    /** The certificates, the phone's own first; empty when this phone cannot. May take seconds. */
    static List<byte[]> make(byte[] challenge) {
        final List<byte[]> out = new ArrayList<>();
        try {
            final KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
            g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).setAttestationChallenge(challenge).build());
            g.generateKeyPair();
            final KeyStore s = KeyStore.getInstance(STORE);
            s.load(null);
            final Certificate[] c = s.getCertificateChain(ALIAS);
            for (int i = 0; c != null && i < c.length; i++)
                out.add(c[i].getEncoded());
            s.deleteEntry(ALIAS);
        } catch (GeneralSecurityException | IOException | RuntimeException e) { // ProviderException: the chip or its service failed
            Log.repeat("share", "proof", "share: this phone's security chip gave no answer (" + e.getClass().getSimpleName() + ")");
            out.clear();
        }
        return out;
    }
}
