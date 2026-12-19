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

"""The standard library has no type checker, so this is the check there is: every function and attribute in the
client and its tests has a hint, and every hint in the client names something that exists."""

import ast
import functools
import importlib
import inspect
import pkgutil
import types
import typing
import unittest
from collections.abc import Callable, Iterator
from pathlib import Path

import budget_tui

MODULES = [importlib.import_module(info.name) for info in pkgutil.iter_modules(budget_tui.__path__, "budget_tui.")]
SOURCES = sorted(path for folder in (Path(budget_tui.__file__).parent, Path(__file__).parent)
                 for path in folder.glob("*.py"))


def functions_of(owner: types.ModuleType | type, module: types.ModuleType) -> Iterator[Callable[..., object]]:
    """The functions written in the module's own file that are attributes of the module or of one of its classes."""
    for value in vars(owner).values():
        match value:
            case staticmethod() | classmethod():
                value = value.__func__
            case property():
                value = value.fget
            case functools.cached_property():
                value = value.func
        if inspect.isfunction(value) and value.__code__.co_filename == module.__file__:
            yield value


def classes_of(module: types.ModuleType) -> list[type]:
    return [value for value in vars(module).values() if inspect.isclass(value) and value.__module__ == module.__name__]


def own_attributes(cls: ast.ClassDef) -> tuple[set[str], set[str]]:
    """The names a class's methods assign on self or cls, and the names the class gives a hint for."""
    assigned, hinted = set(), set()
    for node in ast.walk(cls):
        match node:
            case ast.AnnAssign(target=ast.Name(id=name)) if node in cls.body:
                hinted.add(name)
            case ast.AnnAssign(target=ast.Attribute(value=ast.Name(id="self" | "cls"), attr=name)):
                hinted.add(name)
            case ast.Assign(targets=targets):
                for target in targets:
                    for part in target.elts if isinstance(target, ast.Tuple) else [target]:
                        match part:
                            case ast.Attribute(value=ast.Name(id="self" | "cls"), attr=name):
                                assigned.add(name)
    return assigned, hinted


def body_annotations(tree: ast.Module) -> Iterator[ast.AnnAssign]:
    """Annotated assignments inside functions, such as `self.stack: list[Entry] = []`, which Python never evaluates."""
    for function in ast.walk(tree):
        if isinstance(function, ast.FunctionDef):
            yield from (node for node in ast.walk(function) if isinstance(node, ast.AnnAssign))


class TypeHintsTest(unittest.TestCase):
    def test_every_module_is_checked(self) -> None:
        names = {module.__name__.removeprefix("budget_tui.") for module in MODULES}
        self.assertLessEqual({"__main__", "app", "cli", "controller", "layout", "protocol", "rpc", "term", "views"},
                             names)

    def test_every_function_has_hints(self) -> None:
        self.assertGreater(len(SOURCES), len(MODULES))
        for path in SOURCES:
            for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
                if not isinstance(node, ast.FunctionDef):
                    continue
                with self.subTest(file=f"{path.parent.name}/{path.name}", function=node.name, line=node.lineno):
                    spec = node.args
                    params = [*spec.posonlyargs, *spec.args, *spec.kwonlyargs, spec.vararg, spec.kwarg]
                    bare = [p.arg for p in params if p is not None and p.annotation is None]
                    self.assertLessEqual(set(bare), {"self", "cls"})
                    self.assertIsNotNone(node.returns, "no return hint")

    def test_every_attribute_has_a_hint(self) -> None:
        for path in SOURCES:
            for node in ast.walk(ast.parse(path.read_text(encoding="utf-8"))):
                if isinstance(node, ast.ClassDef):
                    with self.subTest(file=f"{path.parent.name}/{path.name}", cls=node.name):
                        assigned, hinted = own_attributes(node)
                        self.assertLessEqual(assigned, hinted)

    def test_every_hint_names_something_defined(self) -> None:
        for module in MODULES:
            targets = [module, *functions_of(module, module)]
            for cls in classes_of(module):
                targets += [cls, *functions_of(cls, module)]
            for target in targets:
                with self.subTest(module=module.__name__, target=getattr(target, "__qualname__", "module")):
                    typing.get_type_hints(target)

    def test_every_type_alias_names_something_defined(self) -> None:
        aliases = [(module, value) for module in MODULES for value in vars(module).values()
                   if isinstance(value, typing.TypeAliasType) and value.__module__ == module.__name__]
        self.assertGreater(len(aliases), 5)
        for module, alias in aliases:
            with self.subTest(module=module.__name__, alias=alias.__name__):
                self.assertIsNotNone(alias.__value__)

    def test_every_hint_inside_a_function_names_something_defined(self) -> None:
        for module in MODULES:
            tree = ast.parse(Path(module.__file__).read_text(encoding="utf-8"))
            for node in body_annotations(tree):
                with self.subTest(module=module.__name__, line=node.lineno):
                    eval(compile(ast.Expression(node.annotation), module.__file__, "eval"), vars(module))

    def test_an_undefined_name_is_caught(self) -> None:
        def function(x: Undefined) -> None: ...  # noqa: F821

        class Class:
            x: Undefined  # noqa: F821

        type Alias = list[Undefined]  # noqa: F821
        for broken in (lambda: typing.get_type_hints(function), lambda: typing.get_type_hints(Class),
                       lambda: Alias.__value__):
            with self.assertRaises(NameError):
                broken()


if __name__ == "__main__":
    unittest.main()
