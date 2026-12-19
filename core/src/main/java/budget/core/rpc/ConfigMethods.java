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

package budget.core.rpc;

import budget.core.app.ConfigApplyService;
import budget.core.app.ConfigApplyService.Applied;
import budget.core.app.ConfigExportService;
import budget.core.app.Page;
import budget.core.model.DomainException;
import budget.core.rpc.UiMethods.UploadFile;
import budget.core.view.Download;
import budget.core.view.Message;
import budget.core.view.UiResult;
import budget.core.view.forms.ConfigForms;
import budget.core.view.screens.ConfigPlanScreen;
import budget.core.view.screens.Paging;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the user authored, as a file (04 §4). {@code config.export} answers the file as a download.
 * {@code config.apply.form} asks for a file; its submit is {@code config.apply}, which answers the screen of
 * what the file would change, or of what is wrong with it. That screen is named by the file itself, and its
 * {@code Apply} sends the file again with the hash of what was shown: only then is anything applied, and the
 * answer is {@code pop}, back to where the form was opened.
 */
final class ConfigMethods {
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("uuuuMMdd-HHmm");

    private final ConfigExportService export;
    private final ConfigApplyService config;
    private final Clock clock;
    private final Pages pages;

    ConfigMethods(ConfigExportService export, ConfigApplyService config, Clock clock, Pages pages) {
        this.export = export;
        this.config = config;
        this.clock = clock;
        this.pages = pages;
    }

    public record ApplyValues(UploadFile file) {}

    /**
     * {@code values} is the form's submit; {@code file} is what the screen of changes is named by; with
     * {@code sha256}, the hash of the file whose changes were shown, the file is applied.
     */
    public record ApplyParams(ApplyValues values, UploadFile file, String sha256) {
        public ApplyParams {
            if (sha256 != null && file == null) {
                throw new IllegalArgumentException("sha256 comes with file");
            }
        }

        UploadFile sent() {
            return file != null ? file : values == null ? null : values.file();
        }
    }

    /** The {@code more} call of the transactions a file changes (05 §12): the file the screen is named by. */
    public record PlanMore(UploadFile file, Integer after) {
        public PlanMore {
            if (file == null) {
                throw new IllegalArgumentException("file is required");
            }
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of("config.export", NoParams.class, p -> download(export.export())),
                RpcMethod.of("config.apply.form", NoParams.class,
                        p -> UiResult.none().withForm(ConfigForms.apply(null))),
                RpcMethod.of(ConfigPlanScreen.METHOD, ApplyParams.class, this::apply),
                RpcMethod.of(Paging.more(ConfigPlanScreen.METHOD), PlanMore.class, p -> {
                    Page page = pages.after(p.after());
                    return ConfigPlanScreen.more(named(p.file()), config.plan(p.file().bytes(), page), page);
                }));
    }

    /** The file as a download named by the minute. */
    private UiResult download(String yaml) {
        String name = "budget-config-" + MINUTE.format(LocalDateTime.now(clock)) + ".yaml";
        return UiResult.none().withDownload(Download.of(name, "application/yaml",
                yaml.getBytes(StandardCharsets.UTF_8)));
    }

    /** The file as the screen of its changes is named by it. */
    private static Map<String, Object> named(UploadFile file) {
        Map<String, Object> named = new LinkedHashMap<>();
        named.put("name", file.name());
        named.put("data_b64", file.dataB64());
        return named;
    }

    private UiResult apply(ApplyParams p) {
        UploadFile file = p.sent();
        if (file == null) {
            return UiResult.none().withForm(ConfigForms.apply(p.values() == null ? null : ConfigForms.NO_FILE));
        }
        if (p.sha256() == null) {
            Page page = pages.first();
            return UiResult.push(ConfigPlanScreen.build(file.name(), named(file), config.plan(file.bytes(), page),
                    page));
        }
        if (!p.sha256().equals(ConfigApplyService.sha256(file.bytes()))) {
            throw new DomainException(ConfigForms.NOT_PLANNED);
        }
        Applied applied = config.apply(file.bytes());
        return UiResult.pop().withMessage(Message.info(applied.changeId() == null ? Message.UNCHANGED
                : ConfigForms.applied(applied.plan())));
    }
}
