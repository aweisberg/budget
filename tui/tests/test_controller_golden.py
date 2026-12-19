# Copyright 2026 Ariel Weisberg
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import unittest

from budget_tui import app, protocol
from budget_tui.controller import Controller, cursor_rows
from budget_tui.protocol import Screen
from budget_tui.term import Key
from tests.support import CLIENT, Core, golden_pages, goldens, screen

def on_screen(s: Screen) -> tuple[Controller, Core]:
    fake = Core(otherwise={"nav": "none"})
    c = Controller(fake, on_download=lambda d: None)
    c.apply({"nav": "push", "screen": s})
    return c, fake


class GoldenTest(unittest.TestCase):
    def test_there_are_golden_results(self) -> None:
        names = [name for name, _ in goldens()]
        self.assertGreater(len(names), 40)
        self.assertTrue(any(r.get("download") for _, r in goldens()))

    def test_no_action_has_a_key_that_the_client_keeps_for_itself(self) -> None:
        # Such a key never reaches the actions (07 §3): the client moves, reloads, goes back or shows the help.
        kept = {*app.STEPS, *app.PAGES, "q", "?", "r", " ", Key.ESC, Key.TAB}
        for name, result in goldens():
            for action in result.get("screen", {}).get("actions", []):
                with self.subTest(name, action=action["id"]):
                    self.assertNotIn(action["key"], kept)

    def test_apply_accepts_every_result(self) -> None:
        home = screen("ui.home")
        for name, result in goldens():
            with self.subTest(name):
                downloads = []
                fake = Core(otherwise={"nav": "push", "screen": home})
                c = Controller(fake, on_download=downloads.append)
                c.apply({"nav": "push", "screen": home})
                c.apply(result)
                self.assertEqual(c.message, result.get("message"))
                self.assertEqual(c.form, result.get("form"))
                self.assertEqual(downloads, [result["download"]] if "download" in result else [])
                if result["nav"] == "push":
                    self.assertEqual([e.screen for e in c.stack], [home, result["screen"]])
                elif result["nav"] == "replace":
                    self.assertEqual([e.screen for e in c.stack], [result["screen"]])
                else:
                    self.assertEqual(len(c.stack), 1)

    def test_every_action_sends_its_call_with_only_the_merges(self) -> None:
        for name, result in goldens():
            if "screen" not in result:
                continue
            s = result["screen"]
            for action in s["actions"]:
                with self.subTest(name, action=action["id"]):
                    c, fake = on_screen(s)
                    with_ref = [r for r in cursor_rows(s) if "ref" in r]
                    if with_ref:
                        c.move_cursor(with_ref[-1]["id"])
                    c.run_action(action)
                    if action["scope"] != "screen" and not with_ref:
                        self.assertEqual(fake.calls, [])
                        continue
                    (method, params), = fake.calls
                    self.assertEqual(method, action["call"]["method"])
                    merges = {"client": CLIENT}
                    if action["scope"] == "row":
                        merges["ref"] = with_ref[-1]["ref"]
                    elif action["scope"] == "selection":
                        merges["refs"] = [with_ref[-1]["ref"]]
                    self.assertEqual({k: params[k] for k in params if k not in merges}, action["call"]["params"])
                    self.assertEqual({k: params[k] for k in merges}, merges)

    def test_every_more_call_on_file_is_what_the_client_sends_and_its_answer_is_taken(self) -> None:
        requests = list(golden_pages())
        self.assertGreater(len(requests), 3)
        for name, request, answer in requests:
            more = {"method": request["method"],
                    "params": {k: v for k, v in request["params"].items() if k != "client"}}
            first = [s for _, r in goldens() if (s := r.get("screen")) and more in
                     [b.get("more") for b in s["blocks"]]]
            sent = request["params"] | {"client": CLIENT}  # the request on file is a narrower client's
            with self.subTest(name):
                self.assertTrue(first, "no golden screen has this call as the more of a list")
                c, fake = on_screen(first[0])
                fake.otherwise = answer
                block, = protocol.unfinished(c.screen)
                before = protocol.loaded(block)
                self.assertTrue(c.more(block))
                self.assertEqual(fake.calls, [(request["method"], sent)])
                self.assertEqual(protocol.loaded(block) - before, len(answer["rows"]["rows"]))
                self.assertEqual(block.get("more"), answer["rows"].get("more"))
                self.assertEqual([r["kind"] for r in block["rows"]][-1:],
                                 [r["kind"] for r in first[0]["blocks"][c.screen["blocks"].index(block)]["rows"]][-1:])

    def test_every_form_submits_its_call_with_values(self) -> None:
        for name, result in goldens():
            if "form" not in result:
                continue
            with self.subTest(name):
                c, fake = on_screen(screen("ui.home"))
                c.apply(result)
                values = {f["name"]: f.get("value", "") for f in result["form"]["fields"]}
                c.submit_form(values)
                (method, params), = fake.calls
                submit = result["form"]["submit"]
                self.assertEqual(method, submit["method"])
                self.assertEqual(params, dict(submit["params"], values=values, client=CLIENT))


if __name__ == "__main__":
    unittest.main()
