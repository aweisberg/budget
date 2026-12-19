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

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The peers allowed to talk to the core (06 §3): IPv4 CIDR ranges. An IPv6 peer is always refused. */
public final class AddressFilter {
    public static final List<String> DEFAULT = List.of("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16");

    private static final String OCTET = "(0|[1-9][0-9]{0,2})";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "\\." + OCTET + "\\." + OCTET + "\\." + OCTET);
    private static final Pattern PREFIX = Pattern.compile("0|[1-9][0-9]?");

    private record Range(int network, int mask) {}

    private final List<String> cidrs;
    private final List<Range> ranges;

    /** Throws {@link IllegalArgumentException} naming the first entry that is not an IPv4 CIDR. */
    public AddressFilter(List<String> cidrs) {
        this.cidrs = List.copyOf(cidrs);
        this.ranges = this.cidrs.stream().map(AddressFilter::range).toList();
    }

    public List<String> cidrs() {
        return cidrs;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AddressFilter f && f.cidrs.equals(cidrs);
    }

    @Override
    public int hashCode() {
        return cidrs.hashCode();
    }

    @Override
    public String toString() {
        return cidrs.toString();
    }

    public boolean allows(InetAddress peer) {
        if (!(peer instanceof Inet4Address)) {
            return false;
        }
        byte[] b = peer.getAddress();
        int value = (b[0] & 0xff) << 24 | (b[1] & 0xff) << 16 | (b[2] & 0xff) << 8 | (b[3] & 0xff);
        return ranges.stream().anyMatch(r -> (value & r.mask()) == r.network());
    }

    /** True for a dotted-quad IPv4 literal without leading zeros. */
    public static boolean isIpv4(String text) {
        return ipv4(text) != null;
    }

    private static Integer ipv4(String text) {
        Matcher m = IPV4.matcher(text);
        if (!m.matches()) {
            return null;
        }
        int value = 0;
        for (int i = 1; i <= 4; i++) {
            int octet = Integer.parseInt(m.group(i));
            if (octet > 255) {
                return null;
            }
            value = value << 8 | octet;
        }
        return value;
    }

    private static Range range(String cidr) {
        int slash = cidr.indexOf('/');
        Integer network = slash < 0 ? null : ipv4(cidr.substring(0, slash));
        String prefix = slash < 0 ? "" : cidr.substring(slash + 1);
        if (network == null || !PREFIX.matcher(prefix).matches() || Integer.parseInt(prefix) > 32) {
            throw new IllegalArgumentException("'" + cidr + "' is not an IPv4 CIDR such as 192.168.0.0/16");
        }
        int bits = Integer.parseInt(prefix);
        int mask = bits == 0 ? 0 : -1 << (32 - bits);
        if ((network & ~mask) != 0) {
            throw new IllegalArgumentException("'" + cidr + "' has host bits set after /" + bits);
        }
        return new Range(network, mask);
    }
}
