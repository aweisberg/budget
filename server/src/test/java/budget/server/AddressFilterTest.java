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

package budget.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AddressFilterTest {
    private static final AddressFilter DEFAULT = new AddressFilter(AddressFilter.DEFAULT);

    private static InetAddress ip(String literal) throws Exception {
        return InetAddress.getByName(literal);
    }

    @ParameterizedTest
    @CsvSource({
        "127.0.0.0, 127.255.255.255, 126.255.255.255, 128.0.0.0",
        "10.0.0.0, 10.255.255.255, 9.255.255.255, 11.0.0.0",
        "172.16.0.0, 172.31.255.255, 172.15.255.255, 172.32.0.0",
        "192.168.0.0, 192.168.255.255, 192.167.255.255, 192.169.0.0"
    })
    void eachDefaultRangeAcceptsItsEdgesAndRefusesJustOutside(String first, String last, String below, String above)
            throws Exception {
        assertTrue(DEFAULT.allows(ip(first)));
        assertTrue(DEFAULT.allows(ip(last)));
        assertFalse(DEFAULT.allows(ip(below)));
        assertFalse(DEFAULT.allows(ip(above)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"::1", "fe80::1", "fd00::1", "2001:db8::1"})
    void anIpv6PeerIsRefused(String literal) throws Exception {
        assertFalse(new AddressFilter(List.of("0.0.0.0/0")).allows(ip(literal)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.0.0.0", "10.0.0.0/33", "10.0.0.256/32", "10.0.0/8", "010.0.0.0/8", "10.0.0.1/8",
        "10.0.0.0/08", "10.0.0.0/", "::1/128", "ten/8", " 10.0.0.0/8"})
    void aBadCidrIsRefused(String cidr) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new AddressFilter(List.of(cidr)));
        assertTrue(e.getMessage().contains("'" + cidr + "'"), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource({"0.0.0.0/0, 203.0.113.9, true", "192.168.1.20/32, 192.168.1.20, true",
        "192.168.1.20/32, 192.168.1.21, false"})
    void prefixesAtTheEnds(String cidr, String peer, boolean allowed) throws Exception {
        assertEquals(allowed, new AddressFilter(List.of(cidr)).allows(ip(peer)));
    }
}
