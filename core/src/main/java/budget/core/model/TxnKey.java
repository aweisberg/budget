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

package budget.core.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * A ledger transaction's key (02 §3): {@code "t"} and the first 24 characters of lowercase base32 of
 * SHA-256 over {@code account_id ␟ class ␟ identity}. Frozen once real data is imported.
 */
public record TxnKey(String value) {
    public static final String POSTED = "posted";
    public static final String PENDING = "pending";

    private static final char SEPARATOR = '\u001F';
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyz234567";
    private static final int LENGTH = 24;

    public TxnKey {
        Objects.requireNonNull(value, "value");
        if (value.length() != LENGTH + 1 || value.charAt(0) != 't') {
            throw new IllegalArgumentException("txn key must be 't' and 24 base32 characters");
        }
        for (int i = 1; i < value.length(); i++) {
            if (ALPHABET.indexOf(value.charAt(i)) < 0) {
                throw new IllegalArgumentException("txn key has a character outside lowercase base32");
            }
        }
    }

    /** Validates an existing key string. */
    public static TxnKey parse(String value) {
        return new TxnKey(value);
    }

    /** Computes the key; {@code txnClass} is {@link #POSTED} or {@link #PENDING}. */
    public static TxnKey of(String accountId, String txnClass, String identity) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(identity, "identity");
        if (accountId.isEmpty() || accountId.indexOf(SEPARATOR) >= 0) {
            throw new IllegalArgumentException("account id must be non-empty and free of U+001F");
        }
        if (!POSTED.equals(txnClass) && !PENDING.equals(txnClass)) {
            throw new IllegalArgumentException("txn class must be posted or pending");
        }
        byte[] hash = sha256(accountId + SEPARATOR + txnClass + SEPARATOR + identity);
        StringBuilder sb = new StringBuilder(LENGTH + 1).append('t');
        int buffer = 0;
        int bits = 0;
        for (int i = 0; sb.length() <= LENGTH; ) {
            if (bits < 5) {
                buffer = (buffer << 8) | (hash[i++] & 0xff);
                bits += 8;
            }
            bits -= 5;
            sb.append(ALPHABET.charAt((buffer >>> bits) & 31));
        }
        return new TxnKey(sb.toString());
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
