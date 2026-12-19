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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PkiConfigTest {
    @Test
    void readsTheFlowForm() throws Exception {
        PkiConfig config = PkiConfig.parse("""
                server:
                  names: [core-mac.local, dev-mac.local, localhost]
                  ips: [192.168.1.20]          # optional
                  port: 8443
                clients: [tui-laptop, ios-phone]
                """);
        assertEquals(List.of("core-mac.local", "dev-mac.local", "localhost"), config.names());
        assertEquals(List.of(InetAddress.ofLiteral("192.168.1.20")), config.ips());
        assertEquals(8443, config.port());
        assertEquals(List.of("tui-laptop", "ios-phone"), config.clients());
    }

    @Test
    void readsTheBlockFormQuotesAndComments() throws Exception {
        PkiConfig config = PkiConfig.parse("""
                # inputs
                server:
                    names:
                      - "core-mac.local"
                      - 'localhost'
                    ips:
                      - ::1

                    port: 9443
                clients:
                - tui-laptop
                """);
        assertEquals(List.of("core-mac.local", "localhost"), config.names());
        assertEquals(List.of(InetAddress.ofLiteral("::1")), config.ips());
        assertEquals(9443, config.port());
        assertEquals(List.of("tui-laptop"), config.clients());
    }

    @Test
    void optionalPartsDefault() throws Exception {
        PkiConfig config = PkiConfig.parse("server:\n  names: [localhost]\n");
        assertEquals(List.of(), config.ips());
        assertEquals(8443, config.port());
        assertEquals(List.of(), config.clients());
        assertEquals(List.of(), PkiConfig.parse(Pki.STARTER_CONFIG).clients());
    }

    @Test
    void aMissingFileIsAnInputError(@TempDir Path dir) {
        PkiException e = assertThrows(PkiException.class, () -> PkiConfig.read(dir.resolve("pki.yaml")));
        assertEquals("no pki.yaml at " + dir.resolve("pki.yaml"), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            clients: [a]                                   | pki.yaml: server must be a mapping with names
            server:\\n  ips: [10.0.0.1]                    | pki.yaml: server.names is missing or empty
            server:\\n  names: []                          | pki.yaml: server.names is missing or empty
            server:\\n  names: localhost                   | pki.yaml: server.names must be a list
            server:\\n  names: [core_mac.local]            | pki.yaml: server.names: 'core_mac.local' is not a host name
            server:\\n  names: [-core.local]               | pki.yaml: server.names: '-core.local' is not a host name
            server:\\n  names: [core..local]               | pki.yaml: server.names: 'core..local' is not a host name
            server:\\n  names: [10.0.0.1]                  | pki.yaml: server.names: '10.0.0.1' is not a host name
            server:\\n  names: [localhost]\\n  ips: [300.1.1.1] | pki.yaml: server.ips: '300.1.1.1' is not an IP address
            server:\\n  names: [localhost]\\n  ips: [10.1]  | pki.yaml: server.ips: '10.1' is not an IP address
            server:\\n  names: [localhost]\\n  ips: [nas.local] | pki.yaml: server.ips: 'nas.local' is not an IP address
            server:\\n  names: [localhost]\\n  port: 0      | pki.yaml: server.port must be a number from 1 to 65535
            server:\\n  names: [localhost]\\n  host: x      | pki.yaml: unknown key server.host
            server:\\n  names: [localhost]\\nclients: [Tui] | pki.yaml: clients: 'Tui' is not a client name ([a-z0-9-]{1,40})
            server:\\n  names: [localhost]\\nclients: [tui_laptop] | pki.yaml: clients: 'tui_laptop' is not a client name ([a-z0-9-]{1,40})
            server:\\n  names: [localhost]\\nport: 1       | pki.yaml: unknown key port
            server:\\n  names: [localhost\\n            | pki.yaml line 2: a list must end with ]
            server:\\n  names: [a,,b]                      | pki.yaml line 2: unexpected value ''
            server:\\n  names: [localhost]\\n names: [x]   | pki.yaml line 3: unexpected indentation
            server:\\n  names: [localhost]\\n  names: [x]  | pki.yaml line 3: duplicate key names
            server:\\n\\tnames: [localhost]                | pki.yaml line 2: tab in indentation
            '  server:'                                    | pki.yaml line 1: unexpected indentation
            just text                                      | pki.yaml line 1: expected 'key: value'
            """)
    void badFilesAreRefusedWithClearErrors(String text, String message) {
        String yaml = text.replace("\\n", "\n").replace("\\t", "\t");
        assertEquals(message, assertThrows(PkiException.class, () -> PkiConfig.parse(yaml)).getMessage());
    }

    @Test
    void clientNames() {
        assertEquals(true, PkiConfig.isClientName("a".repeat(40)));
        assertEquals(false, PkiConfig.isClientName("a".repeat(41)));
        assertEquals(false, PkiConfig.isClientName(""));
        assertEquals(false, PkiConfig.isClientName("../x"));
    }
}
