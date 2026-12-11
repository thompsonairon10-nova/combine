package com.nova.agent;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.locks.ReentrantLock;
import javax.crypto.SecretKey;

/**
 * v12.6 (Lane E, zip adoption item 5c) — ported from the parallel drop's
 * SecureKeyStore (package com.nova.app), ADAPTED as follows, and only as
 * follows:
 *
 * 1. Package renamed com.nova.app -> com.nova.agent.
 * 2. The drop's one-shot legacy migration (migrateLegacy) is NOT ported.
 *    It copied entries out of an EncryptedSharedPreferences file named
 *    "nova_secure_prefs" — a store the drop's pre-1.6 line shipped and
 *    OUR line never did: grep over our whole tree (src + page) finds no
 *    "nova_secure_prefs" anywhere, so on com.nova.agent the migration
 *    could only ever read an empty/absent store. Dropping it also drops
 *    the port's ONLY androidx.security.crypto dependency
 *    (MasterKey/EncryptedSharedPreferences, security-crypto AAR), which
 *    our build does not carry. If a future build ever needs that
 *    migration, it must come back together with the security-crypto
 *    dependency as an explicit coordinator decision — see REPORT.md D2.
 *
 * Everything else is the drop's class, unchanged: a SharedPreferences
 * file ("nova_vault_prefs") whose values are NovaKeyVault "enc1:"
 * AES-256-GCM tokens under the Keystore alias nova_provider_keys_v1 —
 * one store, one key, one format, the arrangement our NovaKeyVault
 * (byte-identical to the drop's, package aside) was missing: our bridge
 * previously exposed only encryptSecret/decryptSecret over the page's
 * store JSON and had NO native-side key/value vault at all.
 *
 * The crypto itself (encrypt/decrypt, token format, tamper refusal) is
 * JVM-testable via NovaKeyVault; the Keystore-bound getOrCreateKey()
 * call still needs a real device.
 */
public class SecureKeyStore {
    private static final String PREFS = "nova_vault_prefs";
    private final ReentrantLock lock = new ReentrantLock();
    private final SharedPreferences prefs;
    private final SecretKey key;

    public SecureKeyStore(Context ctx) throws Exception {
        this.key = NovaKeyVault.getOrCreateKey(ctx);
        this.prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void put(String name, String value) throws Exception {
        lock.lock();
        try {
            String token = NovaKeyVault.encrypt(key, value);
            prefs.edit().putString(name, token).apply();
        } finally { lock.unlock(); }
    }

    public String get(String name) throws Exception {
        lock.lock();
        try {
            String token = prefs.getString(name, null);
            if (token == null) return null;
            if (token.startsWith(NovaKeyVault.TOKEN_PREFIX)) {
                return NovaKeyVault.decrypt(key, token);
            }
            // Defensive: a value that is not a token is returned as-is.
            return token;
        } finally { lock.unlock(); }
    }

    public boolean contains(String name) {
        return prefs.contains(name);
    }

    public void remove(String name) {
        prefs.edit().remove(name).apply();
    }

    /** Probe: round-trip one throwaway value. True only if Keystore + crypto work. */
    public boolean isAvailable() {
        try {
            String probe = "__probe__" + System.nanoTime();
            put("nova_probe", probe);
            String back = get("nova_probe");
            remove("nova_probe");
            return probe.equals(back);
        } catch (Exception e) {
            return false;
        }
    }
}
