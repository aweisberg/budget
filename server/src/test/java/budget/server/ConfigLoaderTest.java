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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConfigLoaderTest {
    static final Set<String> FORMATS =
            Set.of("bofa-checking-csv", "citi-card-csv", "robinhood-card-csv", "apple-card-csv");

    /** The example of 09 §4, with the assistant's entry as the comment the starter has it as. */
    static final String EXAMPLE = """
            listen: {host: 0.0.0.0, port: 8443}
            allowed_networks: [127.0.0.0/8, 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16]
            accounts:
              - {id: bofa-checking,  name: "BofA Checking",       type: checking,    format: bofa-checking-csv}
              - {id: citi-card,      name: "Citi Card",           type: credit_card, format: citi-card-csv}
              - {id: robinhood-card, name: "Robinhood Gold Card", type: credit_card, format: robinhood-card-csv}
              - {id: apple-card,     name: "Apple Card",          type: credit_card, format: apple-card-csv}
            backup: {hour: 3, keep_daily: 14, keep_monthly: 24}
            # To have Claude suggest rules and categories for what an import leaves uncategorised, name
            # the claude program the core is to run. Without this entry nothing is ever asked. The model, the effort,
            # the seconds one run may take and the most transactions of one job are these when a key is left out;
            # each can be chosen on the forms that ask Claude, until the core is started again.
            # assistant: {program: /Users/you/.local/bin/claude, model: opus, effort: high, timeout_seconds: 600, \
            max_transactions: 100}
            """;

    private final ConfigLoader loader = new ConfigLoader(FORMATS);

    @TempDir
    Path home;

    @Test
    void theExampleLoads() throws Exception {
        CoreConfig c = loader.parse(EXAMPLE);
        assertEquals(new CoreConfig.Listen("0.0.0.0", 8443), c.listen());
        assertEquals(4, c.accounts().size());
        assertEquals(new AccountConfig("robinhood-card", "Robinhood Gold Card", AccountType.CREDIT_CARD,
                "robinhood-card-csv"), c.accounts().get(2));
        assertEquals(AddressFilter.DEFAULT, c.allowedNetworks().cidrs());
        assertEquals(new CoreConfig.Backup(3, 14, 24), c.backup());
        assertNull(c.assistant());
    }

    @Test
    void theAssistantIsOptionalAndOfItOnlyTheProgramIsRequired() throws Exception {
        String entry = "# assistant: {program: /Users/you/.local/bin/claude, model: opus, effort: high, "
                + "timeout_seconds: 600, max_transactions: 100}";
        assertEquals(new CoreConfig.Assistant("/Users/you/.local/bin/claude", "opus", "high", 600, 100),
                loader.parse(EXAMPLE.replace(entry, entry.substring(2))).assistant());
        assertEquals(new CoreConfig.Assistant("claude", "opus", "high", 600, 100), assistant("{program: claude}"),
                "the starter file's entry spells out what a key left out comes to");
        assertEquals(new CoreConfig.Assistant("/opt/stand in", "invented-model", "xhigh", 45, 100),
                loader.parse(EXAMPLE + "assistant:\n  program: \"/opt/stand in\"\n  model: invented-model\n"
                        + "  effort: xhigh\n  timeout_seconds: 45\n").assistant());
        assertEquals(List.of(new CoreConfig.Assistant("claude", "opus", "high", 1, 1),
                new CoreConfig.Assistant("claude", "opus", "high", 3600, 1000)),
                List.of(assistant("{program: claude, timeout_seconds: 1, max_transactions: 1}"),
                        assistant("{program: claude, timeout_seconds: 3600, max_transactions: 1000}")),
                "each bound of the two numbers");
    }

    private CoreConfig.Assistant assistant(String entry) throws StartupException {
        return loader.parse(EXAMPLE + "assistant: " + entry + "\n").assistant();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "'{model: invented}'                        | missing key 'assistant.program'",
        "'{program: claude, tools: all}'            | unknown key 'tools' in assistant",
        "'{program: \"\"}'                            | assistant.program must name the program to run",
        "'{program: 7}'                             | assistant.program must be text",
        "'{program: claude, model: \"\"}'             | assistant.model must name a model",
        "'{program: claude, effort: highest}'       | assistant.effort 'highest' is not one of low, medium, high, "
                + "xhigh, max",
        "'{program: claude, effort: 3}'             | assistant.effort must be text",
        "'{program: claude, timeout_seconds: 0}'    | assistant.timeout_seconds 0 is out of range 1 to 3600",
        "'{program: claude, timeout_seconds: 3601}' | assistant.timeout_seconds 3601 is out of range 1 to 3600",
        "'{program: claude, timeout_seconds: soon}' | assistant.timeout_seconds must be a whole number",
        "'{program: claude, max_transactions: 0}'   | assistant.max_transactions 0 is out of range 1 to 1000",
        "'{program: claude, max_transactions: 1001}'| assistant.max_transactions 1001 is out of range 1 to 1000",
        "'{program: claude, max_transactions: 1.5}' | assistant.max_transactions must be a whole number",
        "'{program: claude, max_transaction: 50}'   | unknown key 'max_transaction' in assistant",
        "'claude'                                   | assistant must be a mapping"
    })
    void theAssistantIsReadStrictly(String entry, String message) {
        StartupException e = assertThrows(StartupException.class,
                () -> loader.parse(EXAMPLE + "assistant: " + entry + "\n"));
        assertTrue(e.getMessage().startsWith("core.yaml line 14: ") && e.getMessage().contains(message),
                e.getMessage());
    }

    @Test
    void theStarterIsTheExampleAndIsWrittenWhenAbsent() throws Exception {
        assertEquals(EXAMPLE, ConfigLoader.starter());
        CoreConfig written = loader.load(home.resolve("new-home"));
        assertEquals(EXAMPLE, Files.readString(home.resolve("new-home/core.yaml"), StandardCharsets.UTF_8));
        assertEquals(loader.parse(EXAMPLE), written);
    }

    @Test
    void anExistingFileIsReadNotReplaced() throws Exception {
        String mine = EXAMPLE.replace("port: 8443", "port: 9443");
        Files.writeString(home.resolve("core.yaml"), mine, StandardCharsets.UTF_8);
        assertEquals(9443, loader.load(home).listen().port());
        assertEquals(mine, Files.readString(home.resolve("core.yaml"), StandardCharsets.UTF_8));
    }

    @Test
    void blockStyleAndADefaultNetworkListLoad() throws Exception {
        CoreConfig c = loader.parse("""
                listen:
                  host: 127.0.0.1
                  port: 0
                accounts: []
                backup:
                  hour: 0
                  keep_daily: 0
                  keep_monthly: 0
                """);
        assertEquals(0, c.listen().port());
        assertEquals(new CoreConfig.Backup(0, 0, 0), c.backup());
        assertTrue(c.allowedNetworks().allows(InetAddress.getByName("192.168.4.4")));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "unknown top key      | 'keep_monthly: 24}' | 'keep_monthly: 24}\\ncolour: blue' | 9 | unknown key 'colour'",
        "unknown nested key   | 'port: 8443}'             | 'port: 8443, tls: yes}'                  | 1  | unknown key 'tls' in listen",
        "unknown account key  | 'type: checking,'         | 'type: checking, colour: red,'           | 4  | unknown key 'colour' in accounts[0]",
        "missing top key      | 'backup: {hour: 3, keep_daily: 14, keep_monthly: 24}\\n' | ''      | 1  | missing key 'backup'",
        "missing nested key   | ', port: 8443'            | ''                                       | 1  | missing key 'listen.port'",
        "missing account key  | ', format: apple-card-csv' | ''                                      | 7  | missing key 'accounts[3].format'",
        "duplicate key        | 'keep_monthly: 24}' | 'keep_monthly: 24}\\nbackup: {}' | 9 | duplicate key 'backup'",
        "port as text         | 'port: 8443'              | 'port: \"8443\"'                         | 1  | listen.port must be a whole number",
        "port too high        | 'port: 8443'              | 'port: 65536'                            | 1  | listen.port 65536 is out of range 0 to 65535",
        "port negative        | 'port: 8443'              | 'port: -1'                               | 1  | listen.port -1 is out of range",
        "host not IPv4        | 'host: 0.0.0.0'           | 'host: core-mac.local'                   | 1  | listen.host must be an IPv4 address",
        "list as mapping      | '[127.0.0.0/8, 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16]' | '10.0.0.0/8' | 2 | allowed_networks must be a list",
        "hour out of range    | 'hour: 3'                 | 'hour: 24'                               | 8  | backup.hour 24 is out of range 0 to 23",
        "bad CIDR             | '172.16.0.0/12'           | '172.16.0.0/33'                          | 2  | allowed_networks[2]: '172.16.0.0/33' is not an IPv4 CIDR",
        "duplicate account id | 'id: apple-card'          | 'id: citi-card'                          | 7  | accounts[3].id: duplicate account id 'citi-card'",
        "id upper case        | 'id: citi-card'           | 'id: Citi-Card'                          | 5  | accounts[1].id 'Citi-Card' must match [a-z0-9-]{1,40}",
        "id with underscore   | 'id: citi-card'           | 'id: citi_card'                          | 5  | accounts[1].id 'citi_card' must match",
        "id with space        | 'id: citi-card'           | 'id: \"citi card\"'                    | 5  | accounts[1].id 'citi card' must match",
        "id empty             | 'id: citi-card'           | 'id: \"\"'                             | 5  | accounts[1].id '' must match",
        "id of 41             | 'id: citi-card'           | 'id: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' | 5 | must match [a-z0-9-]{1,40}",
        "id as number         | 'id: citi-card'           | 'id: 42'                                 | 5  | accounts[1].id must be text",
        "unknown format id    | 'format: citi-card-csv'   | 'format: citi-card-ofx'                  | 5  | accounts[1].format: unknown format id 'citi-card-ofx'",
        "unknown type         | 'type: checking'          | 'type: brokerage'                        | 4  | accounts[0].type 'brokerage' is not one of checking, savings, credit_card",
        "name as number       | '\"Apple Card\"'          | '2024'                                   | 7  | accounts[3].name must be text",
        "bad YAML             | 'keep_monthly: 24}' | 'keep_monthly: 24' | 8 | not valid YAML"
    })
    void eachStrictnessRuleNamesTheKeyAndTheLine(String rule, String from, String to, int line, String message) {
        String text = EXAMPLE.replace(from.replace("\\n", "\n"), to.replace("\\n", "\n"));
        assertFalse(text.equals(EXAMPLE), rule);
        StartupException e = assertThrows(StartupException.class, () -> loader.parse(text));
        assertTrue(e.getMessage().startsWith("core.yaml line " + line + ": "), e.getMessage());
        assertTrue(e.getMessage().contains(message), e.getMessage());
    }

    @Test
    void anIdOfFortyLowercaseLettersDigitsAndHyphensLoads() throws Exception {
        String id = "a-0123456789-0123456789-0123456789-bcdef";
        assertEquals(40, id.length());
        assertEquals(id, loader.parse(EXAMPLE.replace("id: citi-card", "id: " + id)).accounts().get(1).id());
    }

    @Test
    void anEmptyFileIsRefused() {
        StartupException e = assertThrows(StartupException.class, () -> loader.parse("# nothing\n"));
        assertEquals("core.yaml line 1: the file is empty", e.getMessage());
    }
}
