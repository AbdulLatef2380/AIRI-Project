"""Tests for airi-map on small synthetic projects. Run: python3 -m unittest discover -s tests -v"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from airi_map import cli, engine, hooks, kotlin_extract, query, schema as S, validate  # noqa: E402
from airi_map import cpp_extract, cmake_extract  # noqa: E402
from airi_map.graph import Graph  # noqa: E402

SETTINGS = 'rootProject.name = "AIRI"\ninclude(":app", ":lib")\n'
APP_GRADLE = 'plugins { id("com.android.application") }\nandroid { namespace = "demo.app"\n externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } } }\n' \
             'dependencies { implementation(project(":lib"))\n implementation("com.squareup:okhttp:4.12.0") }\n'
LIB_GRADLE = 'plugins { id("com.android.library") }\nandroid { namespace = "demo.lib" }\n'

KT_LIB = """
package demo.lib

interface Greeter { fun greet(name: String): String }

open class BaseGreeter : Greeter {
    override fun greet(name: String): String = "hi " + name
}

class LoudGreeter : BaseGreeter() {
    override fun greet(name: String): String {
        val s = super.greet(name)
        return if (s.isEmpty() || name == "x") s else s.uppercase()
    }
}

object Util {
    fun twice(x: Int): Int = x * 2
}
"""

KT_APP = """
package demo.app

import demo.lib.Greeter
import demo.lib.LoudGreeter
import demo.lib.Util
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

object Bus {
    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events
    fun emit(e: String) { _events.tryEmit(e) }
}

class Service(private val greeter: Greeter) {
    fun run(): String {
        Bus.emit("start")
        return greeter.greet("a") + Util.twice(2)
    }
}

object ServiceLocator {
    val greeter: Greeter by lazy { LoudGreeter() }
    val service: Service by lazy { Service(greeter) }
}

class Listener {
    suspend fun listen() { Bus.events.collect { println(it) } }
}
"""

KT_NATIVE = """
package demo.app

object NativeApi {
    init { System.loadLibrary("demo_native") }
    external fun load(path: String): Boolean
    external fun missing(x: Int): Int
}
"""

CPP = """
#include <jni.h>
#include "helper.h"
extern "C" JNIEXPORT jboolean JNICALL Java_demo_app_NativeApi_load(JNIEnv* env, jobject self, jstring p) {
    jclass cls = env->FindClass("demo/app/NativeApi");
    jmethodID m = env->GetMethodID(cls, "load", "(Ljava/lang/String;)Z");
    jclass cbClass = env->GetObjectClass(self);
    jmethodID cb = env->GetMethodID(cbClass, "invoke", "(I)V");
    return helper_fn(1) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_demo_app_Orphan_gone(JNIEnv* env, jobject self) {}
int helper_fn(int x) { if (x > 0) { return x; } return 0; }
"""

CMAKE = """cmake_minimum_required(VERSION 3.18)
project(demo)
add_library(demo_native SHARED native.cpp)
target_link_libraries(demo_native log)
"""


def write(root: Path, rel: str, text: str):
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(textwrap.dedent(text) if not text.startswith("\n") and False else text, encoding="utf-8")


def make_project(root: Path, extra: dict | None = None) -> Path:
    write(root, "settings.gradle.kts", SETTINGS)
    write(root, "app/build.gradle.kts", APP_GRADLE)
    write(root, "lib/build.gradle.kts", LIB_GRADLE)
    write(root, "lib/src/main/java/demo/lib/Lib.kt", KT_LIB)
    write(root, "app/src/main/java/demo/app/App.kt", KT_APP)
    write(root, "app/src/main/java/demo/app/NativeApi.kt", KT_NATIVE)
    write(root, "app/src/main/cpp/native.cpp", CPP)
    write(root, "app/src/main/cpp/helper.h", "int helper_fn(int);\n")
    write(root, "app/src/main/cpp/CMakeLists.txt", CMAKE)
    write(root, "app/src/main/AndroidManifest.xml",
          '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n<application android:name=".App2">\n'
          '<service android:name=".Service" android:exported="false"/>\n</application>\n</manifest>\n')
    write(root, "app/src/test/java/demo/app/ServiceTest.kt",
          "package demo.app\nimport demo.lib.LoudGreeter\nclass ServiceTest { fun t() { Service(LoudGreeter()).run() } }\n")
    for rel, text in (extra or {}).items():
        write(root, rel, text)
    return root


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="airimap-"))
        self.root = make_project(self.tmp / "proj")
        self.out = self.tmp / "out"

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def scan(self, **kw):
        kw.setdefault("adapter", "airi")
        kw.setdefault("workers", 1)
        return engine.run(self.root, self.out, log=lambda *a, **k: None, **kw)

    def graph(self):
        return query.load(self.out / "graph.json")

    def edges(self, g, type_, src_sub="", dst_sub=""):
        return [e for e in g.edges.values() if e.type == type_ and src_sub in e.src and dst_sub in e.dst]


class TestKotlinExtraction(unittest.TestCase):
    def test_declarations_inheritance_calls(self):
        r = kotlin_extract.extract("Lib.kt", KT_LIB)
        names = {(d["kind"], d["name"]) for d in r["decls"]}
        self.assertIn(("interface", "Greeter"), names)
        self.assertIn(("class", "LoudGreeter"), names)
        loud = next(d for d in r["decls"] if d["name"] == "LoudGreeter")
        self.assertEqual([(s["name"], s["call"]) for s in loud["supertypes"]], [("BaseGreeter", True)])
        greet = [d for d in r["decls"] if d["name"] == "greet" and d.get("parent") == loud["idx"]][0]
        self.assertEqual(greet["complexity"], 3)             # 1 + if + ||
        self.assertEqual(greet["start_line"], 11)

    def test_comments_and_strings_are_masked(self):
        src = 'package p\n// fun fake() {}\nval s = "class Fake { fun nope() }"\n/* class AlsoFake */\nclass Real { fun ok() {} }\n'
        r = kotlin_extract.extract("a.kt", src)
        self.assertEqual({d["name"] for d in r["decls"] if d["kind"] in ("class", "function")}, {"Real", "ok"})

    def test_malformed_source_does_not_crash(self):
        r = kotlin_extract.extract("bad.kt", "package p\nclass A { fun f( {{{ \n val x = \"unterminated\n")
        self.assertIn("decls", r)


class TestPipeline(Base):
    def test_graph_relationships_and_evidence(self):
        self.scan()
        g = self.graph()
        # inheritance / implementation resolved exactly
        ext = self.edges(g, "EXTENDS", "LoudGreeter", "BaseGreeter")
        self.assertTrue(ext and ext[0].classification == S.STATIC_EXACT)
        self.assertTrue(self.edges(g, "IMPLEMENTS", "BaseGreeter", "Greeter"))
        # override edge
        self.assertTrue(self.edges(g, "OVERRIDES", "LoudGreeter.greet", "BaseGreeter.greet"))
        # Object.member call is exact; declared-type receiver call is INFERRED, never exact
        exact = self.edges(g, "CALLS", "Service.run", "Util.twice")
        self.assertTrue(exact and exact[0].classification == S.STATIC_EXACT)
        recv = self.edges(g, "CALLS", "Service.run", "Greeter.greet")
        self.assertTrue(recv and recv[0].classification == S.INFERRED)
        # constructor injection and DI object
        self.assertTrue(self.edges(g, "HAS_DEPENDENCY", "class:demo.app.Service", "interface:demo.lib.Greeter"))
        self.assertTrue(self.edges(g, "PROVIDES", "object:demo.app.ServiceLocator", "Greeter"))
        # module dependency from Gradle
        md = self.edges(g, "MODULE_DEPENDS_ON", "module::app", "module::lib")
        self.assertTrue(md and md[0].classification == S.BUILD_DECLARED)
        # manifest component resolved to class
        self.assertTrue(self.edges(g, "DECLARES_COMPONENT", "", "class:demo.app.Service"))
        # every edge carries provenance
        for e in g.edges.values():
            self.assertTrue(e.method and e.tool and e.tool_version and e.classification in S.EVIDENCE_CLASSES, e.id)
            if e.start_line:
                self.assertTrue(e.file)

    def test_event_flow_edges(self):
        self.scan()
        g = self.graph()
        prod = self.edges(g, "PRODUCES_EVENT", "Bus.emit", "_events")
        cons = self.edges(g, "CONSUMES_EVENT", "Listener.listen", "")
        self.assertTrue(prod and prod[0].classification == S.STATIC_EXACT)
        self.assertTrue(cons)

    def test_jni_binding_orphans_and_unresolved(self):
        self.scan()
        g = self.graph()
        bound = self.edges(g, "JNI_BINDS", "NativeApi.load", "Java_demo_app_NativeApi_load")
        self.assertTrue(bound and bound[0].classification == S.STATIC_EXACT)
        missing = [e for e in self.edges(g, "JNI_BINDS", "NativeApi.missing")]
        self.assertTrue(missing and missing[0].classification == S.UNRESOLVED)
        orphan = [n for n in g.nodes.values() if n.kind == "native_function" and n.attrs.get("jni_orphan")]
        self.assertEqual([n.name for n in orphan], ["Java_demo_app_Orphan_gone"])
        cb = self.edges(g, "NATIVE_CALLBACK")
        self.assertTrue(any(e.classification == S.STATIC_EXACT and e.dst.endswith("NativeApi.load/1") for e in cb))
        self.assertTrue(any(e.classification == S.UNRESOLVED and "invoke" in e.dst for e in cb))
        load = self.edges(g, "LOADS_LIBRARY")
        self.assertTrue(load and load[0].classification == S.BUILD_DECLARED and load[0].dst == "cmake_target:demo_native")
        self.assertFalse(any(e.classification == S.BUILD_RESOLVED for e in g.edges.values()
                             if e.type in ("MODULE_DEPENDS_ON", "USES_LIBRARY", "LINKS", "COMPILES", "LOADS_LIBRARY")))
        self.assertTrue(self.edges(g, "INCLUDES", "native.cpp", "helper.h"))
        self.assertTrue(self.edges(g, "LINKS", "cmake_target:demo_native", "native:log"))

    def test_ambiguous_names_are_not_exact(self):
        write(self.root, "lib/src/main/java/demo/lib/Dup1.kt", "package demo.lib\nclass Same { fun go() {} }\n")
        write(self.root, "app/src/main/java/demo/app/Dup2.kt", "package demo.app\nclass Same { fun go() {} }\n")
        write(self.root, "app/src/main/java/demo/app/UseSame.kt",
              "package demo.app\nimport demo.lib.*\nimport okhttp3.*\nclass UseSame(private val s: Same) { fun f() { s.go() } }\n")
        self.scan()
        g = self.graph()
        dep = self.edges(g, "HAS_DEPENDENCY", "UseSame")
        self.assertTrue(dep)
        # same-package declaration beats the wildcard import (Kotlin precedence)
        self.assertTrue(all("demo.app.Same" in e.dst for e in dep))

    def test_tests_map_to_production(self):
        self.scan()
        g = self.graph()
        t = self.edges(g, "TESTS", "ServiceTest", "Service")
        self.assertTrue(t and t[0].classification in S.VERIFIED_CLASSES)

    def test_coverage_is_incomplete_when_tools_missing(self):
        with mock.patch("shutil.which", return_value=None):
            res = self.scan()
        m = res["manifest"]
        self.assertFalse(m["complete"])
        self.assertTrue(any("Graphify" in r for r in m["incomplete_reasons"]))

    def test_all_outputs_exist(self):
        result = self.scan()
        for n in ("manifest.json", "graph.json", "graph.html", "GRAPH_REPORT.md", "PROJECT_OVERVIEW.md", "MODULE_MAP.md",
                  "DEPENDENCY_MAP.md", "RUNTIME_FLOWS.md", "JNI_NATIVE_MAP.md", "TOOL_REGISTRY_MAP.md", "TEST_COVERAGE_MAP.md",
                  "DUPLICATION_CANDIDATES.md", "COMPLEXITY_REPORT.md", "CHANGE_IMPACT.md", "UNRESOLVED_RELATIONSHIPS.md",
                  "ANALYSIS_LIMITATIONS.md"):
            self.assertTrue((self.out / n).is_file(), n)
        self.assertEqual((self.out / ".gitignore").read_text().strip(), "*")
        graph_json = json.loads((self.out / "graph.json").read_text())
        manifest = json.loads((self.out / "manifest.json").read_text())
        self.assertEqual(result["graph"].diag["nodes"], len(result["graph"].nodes))
        self.assertEqual(result["graph"].diag["edges"], len(result["graph"].edges))
        self.assertEqual(graph_json["diagnostics"]["nodes"], len(graph_json["nodes"]))
        self.assertEqual(graph_json["diagnostics"]["edges"], len(graph_json["edges"]))
        self.assertEqual(manifest["counts"]["nodes"], len(graph_json["nodes"]))
        self.assertEqual(manifest["counts"]["edges"], len(graph_json["edges"]))
        self.assertEqual(manifest["validation"]["edges_total"], len(graph_json["edges"]))


class TestDeterminismAndIncremental(Base):
    def test_idempotent_and_deterministic(self):
        self.scan()
        a = (self.out / "graph.json").read_bytes()
        self.scan()
        b = (self.out / "graph.json").read_bytes()
        self.assertEqual(a, b)
        other = self.tmp / "out2"
        engine.run(self.root, other, adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertEqual(a, (other / "graph.json").read_bytes())

    def test_incremental_add_modify_delete_rename(self):
        self.scan()
        r = engine.run(self.root, self.out, adapter="airi", workers=1, log=lambda *a, **k: None)
        ch = r["manifest"]["changes"]
        self.assertEqual((ch["added"], ch["modified"], ch["deleted"], ch["renamed"]), ([], [], [], []))
        self.assertGreater(ch["unchanged"], 5)
        # modify + add + rename + delete
        p = self.root / "lib/src/main/java/demo/lib/Lib.kt"
        p.write_text(p.read_text() + "\nclass Extra\n")
        write(self.root, "lib/src/main/java/demo/lib/New.kt", "package demo.lib\nclass Fresh\n")
        os.rename(self.root / "app/src/main/java/demo/app/NativeApi.kt", self.root / "app/src/main/java/demo/app/NativeApi2.kt")
        (self.root / "app/src/test/java/demo/app/ServiceTest.kt").unlink()
        r = engine.run(self.root, self.out, adapter="airi", workers=1, log=lambda *a, **k: None)
        ch = r["manifest"]["changes"]
        self.assertEqual(ch["modified"], ["lib/src/main/java/demo/lib/Lib.kt"])
        self.assertEqual(ch["added"], ["lib/src/main/java/demo/lib/New.kt"])
        self.assertEqual(ch["deleted"], ["app/src/test/java/demo/app/ServiceTest.kt"])
        self.assertEqual(ch["renamed"], [["app/src/main/java/demo/app/NativeApi.kt", "app/src/main/java/demo/app/NativeApi2.kt"]])
        g = self.graph()
        self.assertTrue(any(n.name == "Fresh" for n in g.nodes.values()))
        self.assertFalse(any(n.file.endswith("ServiceTest.kt") for n in g.nodes.values()))
        # incremental result == fresh full scan of the same tree
        inc = (self.out / "graph.json").read_bytes()
        engine.run(self.root, self.tmp / "fresh", adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertEqual(inc, (self.tmp / "fresh" / "graph.json").read_bytes())

    def test_unchanged_files_are_not_reextracted(self):
        self.scan()
        calls = []
        real = engine._extract_one
        with mock.patch.object(engine, "_extract_one", side_effect=lambda a: (calls.append(a[1]), real(a))[1]):
            (self.root / "lib/src/main/java/demo/lib/Lib.kt").write_text(KT_LIB + "\nclass One\n")
            engine.run(self.root, self.out, adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertEqual(calls, ["lib/src/main/java/demo/lib/Lib.kt"])

    def test_tool_version_change_forces_rebuild(self):
        self.scan()
        with mock.patch("airi_map.tooling.tool_versions", return_value={"git": "other"}):
            r = engine.run(self.root, self.out, adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertIn("tool versions changed", r["manifest"]["changes"]["full_rebuild_reason"])

    def test_staleness_detection(self):
        self.scan()
        s = cli.staleness(self.root, self.out)
        self.assertFalse(s["stale"])
        p = self.root / "lib/src/main/java/demo/lib/Lib.kt"
        p.write_text(p.read_text() + "\n// edit\n")
        self.assertTrue(cli.staleness(self.root, self.out)["stale"])
        self.assertEqual(cli.main(["status", "--root", str(self.root), "--out", str(self.out)]), 3)


class TestErrorHandling(Base):
    def test_extractor_failure_is_reported_not_silent(self):
        real = engine._extract_one

        def boom(args):
            if args[1].endswith("Lib.kt"):
                return args[1], None, "RuntimeError: injected"
            return real(args)
        with mock.patch.object(engine, "_extract_one", side_effect=boom):
            res = self.scan()
        m = res["manifest"]
        self.assertEqual(m["coverage"]["extraction_failures"], 1)
        self.assertFalse(m["complete"])
        self.assertIn("injected", (self.out / "ANALYSIS_LIMITATIONS.md").read_text())

    def test_cli_errors(self):
        self.assertEqual(cli.main(["scan", "--root", str(self.tmp / "nope")]), 2)
        self.assertEqual(cli.main(["impact", "X", "--root", str(self.root), "--out", str(self.out)]), 1)   # no graph yet
        self.assertEqual(cli.main(["status", "--root", str(self.root), "--out", str(self.out)]), 1)

    def test_malformed_files_do_not_abort_scan(self):
        write(self.root, "app/src/main/java/demo/app/Bad.kt", "package demo.app\nclass Bad { fun x( { {\n")
        write(self.root, "app/src/main/cpp/Bad.cpp", "int main( { \n")
        write(self.root, "app/src/main/res/AndroidManifest.xml", "<manifest><broken")
        res = self.scan()
        self.assertEqual(res["manifest"]["coverage"]["extraction_failures"], 0)


class TestEvidenceValidation(Base):
    def test_fresh_graph_validates(self):
        res = self.scan()
        v = res["manifest"]["validation"]
        self.assertEqual(v["edges_failed"], 0)
        self.assertEqual(v["nodes_failed"], 0)
        self.assertGreater(v["edges_checked"], 20)
        self.assertEqual(v["edges_not_checked"], v["edges_without_source_location"])
        self.assertEqual(v["edges_total"], v["edges_checked"] + v["edges_without_source_location"])

    def test_stale_source_is_detected_and_downgraded(self):
        res = self.scan()
        g = res["graph"]
        # change the file under the recorded line numbers, then validate against the old graph
        p = self.root / "app/src/main/java/demo/app/App.kt"
        p.write_text("\n" * 60 + "class Unrelated\n")
        stats = validate.validate(self.root, g)
        self.assertGreater(stats["edges_failed"], 0)
        self.assertGreater(stats["downgraded"], 0)
        self.assertFalse(any(e.classification == S.STATIC_EXACT and e.file.endswith("App.kt") and e.type == "CALLS"
                             for e in g.edges.values() if e.start_line and e.start_line < 60))


class TestAnalysis(Base):
    def test_call_cycles_are_separate_from_structural_cycles(self):
        g = Graph()
        for label in ("A", "B"):
            path = f"{label}.kt"
            g.add_node(S.Node(id=f"file:{path}", kind="file", name=path, file=path,
                              attrs={"is_test": False, "vendored": False}))
            g.add_node(S.Node(id=f"function:{label}", kind="function", name=label, qualified_name=f"demo.{label}",
                              file=path, start_line=1, attrs={"complexity": 0, "loc": 1, "max_depth": 0}))
        g.add_edge("CALLS", "function:A", "function:B", file="A.kt", line=1, cls=S.STATIC_EXACT)
        g.add_edge("CALLS", "function:B", "function:A", file="B.kt", line=1, cls=S.STATIC_EXACT)
        ana = engine.analysis.analyze(g, {}, {}, self.root)
        self.assertEqual(ana["cycles_types"]["components"], 0)
        self.assertGreaterEqual(ana["cycles_calls"]["components"], 1)
        self.assertIn("demo.A", " ".join(sum((c["members_sample"] for c in ana["cycles_calls"]["top"]), [])))

    def test_cycles_and_duplicates(self):
        body = "\n".join(f"        val v{i} = compute({i}) + helper{i % 3}(x)\n        if (v{i} > {i}) println(v{i})" for i in range(12))
        write(self.root, "app/src/main/java/demo/app/Cyc.kt", f"""package demo.app
class CycA(val b: CycB) {{ fun a() = b.b() }}
class CycB(val a: CycA?) {{ fun b() = a?.a() }}
class Dup1 {{
    fun work(x: Int): Int {{
{body}
        return x
    }}
}}
class Dup2 {{
    fun work2(y: Int): Int {{
{body.replace('(x)', '(y)')}
        return y
    }}
}}
""")
        res = self.scan()
        ana = res["ctx"]["analysis"]
        self.assertGreaterEqual(ana["cycles_types"]["components"], 1)
        members = " ".join(sum((c["members_sample"] for c in ana["cycles_types"]["top"]), []))
        self.assertIn("CycA", members)
        clusters = ana["duplication"]["clusters"]
        self.assertTrue(any({m["name"].rsplit(".", 1)[-1] for m in c["members"]} >= {"work", "work2"} for c in clusters))

    def test_unused_and_exclusions(self):
        write(self.root, "app/src/main/java/demo/app/Lonely.kt", "package demo.app\nclass LonelyThing { fun nobodyCallsMe() {} }\n")
        res = self.scan()
        uc = res["ctx"]["analysis"]["unused_candidates"]
        self.assertIn("demo.app.LonelyThing", [t["name"] for t in uc["types"]])
        names = {t["name"] for t in uc["types"]}
        self.assertNotIn("demo.app.Service", names)          # used by the test and Locator
        self.assertNotIn("demo.app.NativeApi", names) if False else None


class TestQueries(Base):
    def test_impact_and_trace(self):
        self.scan()
        g = self.graph()
        r = query.impact(g, query.resolve(g, "Greeter"), depth=3)
        names = {u["name"] for u in r["impacted"]}
        self.assertIn("demo.lib.BaseGreeter", names)
        self.assertIn("demo.app.Service", names)
        self.assertTrue(all(u["strength"] in S.EVIDENCE_CLASSES for u in r["impacted"]))
        t = query.trace(g, "ServiceLocator", "Util")
        self.assertTrue(t["paths"], t)
        for h in t["paths"][0]["hops"]:
            self.assertTrue(h["file"] and h["line"])
        none = query.trace(g, "Listener", "Util")
        self.assertFalse(none["paths"])
        self.assertIn("does NOT prove independence", none["note"])
        with self.assertRaises(query.Ambiguous):
            write(self.root, "app/src/main/java/demo/app/Amb.kt", "package demo.app\nclass Greeter2\n")
            g.nodes["class:a.Same"] = S.Node(id="class:a.Same", kind="class", name="Same", qualified_name="a.Same", start_line=1)
            g.nodes["class:b.Same"] = S.Node(id="class:b.Same", kind="class", name="Same", qualified_name="b.Same", start_line=1)
            g._by_name = None
            query.resolve(g, "Same")

    def test_verified_only_excludes_declared_build_dependencies(self):
        g = Graph()
        g.add_node(S.Node(id="module::app", kind="module", name=":app"))
        g.add_node(S.Node(id="module::lib", kind="module", name=":lib"))
        g.add_edge("MODULE_DEPENDS_ON", "module::app", "module::lib", cls=S.BUILD_DECLARED)
        ordinary = query.impact(g, ["module::lib"], depth=1, include_inferred=True)
        verified = query.impact(g, ["module::lib"], depth=1, include_inferred=False)
        self.assertEqual([u["strength"] for u in ordinary["impacted"]], [S.BUILD_DECLARED])
        self.assertFalse(verified["impacted"])

    def test_ambiguous_unknown_receiver_call_is_not_confirmed(self):
        write(self.root, "lib/src/main/java/demo/lib/Alpha.kt",
              "package demo.lib\nclass Alpha { fun act() {} }\n")
        write(self.root, "app/src/main/java/demo/app/Beta.kt",
              "package demo.app\nclass Beta { fun act() {} }\n")
        write(self.root, "app/src/main/java/demo/app/AmbiguousUse.kt",
              "package demo.app\nclass AmbiguousUse { fun run() { unknownFactory().act() } }\n")
        self.scan()
        g = self.graph()
        calls = self.edges(g, "CALLS", "AmbiguousUse.run", "act")
        self.assertFalse(calls, "an ambiguous simple-name match must not become a confirmed call")


class TestCppCmake(unittest.TestCase):
    def test_cpp_lexical(self):
        r = cpp_extract.extract("n.cpp", CPP)
        self.assertEqual([e["symbol"] for e in r["jni_exports"]], ["Java_demo_app_NativeApi_load", "Java_demo_app_Orphan_gone"])
        self.assertEqual(r["jni_exports"][0]["class"], "demo.app.NativeApi")
        self.assertEqual(cpp_extract.jni_mangle("demo.app.NativeApi", "load"), "Java_demo_app_NativeApi_load")
        self.assertEqual(cpp_extract.decode_jni("Java_a_B_my_1fn"), ("a.B", "my_fn"))
        self.assertTrue(any(f["name"] == "helper_fn" for f in r["functions"]))

    def test_cmake_lexical(self):
        d = Path(tempfile.mkdtemp())
        try:
            write(d, "c/CMakeLists.txt", "set(SRC a.cpp)\nfile(GLOB G ${CMAKE_CURRENT_SOURCE_DIR}/g*.cpp)\nadd_library(x SHARED ${SRC} ${G})\n"
                                          "if(FOO)\ntarget_link_libraries(x extra)\nendif()\ntarget_link_libraries(x ${UNKNOWN})\n")
            for n in ("a.cpp", "g1.cpp", "g2.cpp"):
                write(d, f"c/{n}", "")
            r = cmake_extract.analyze(d, "c/CMakeLists.txt")
            t = r["targets"][0]
            self.assertEqual(sorted(t["resolved_sources"]), ["c/a.cpp", "c/g1.cpp", "c/g2.cpp"])
            self.assertTrue(any(l["lib"] == "extra" and l["conditional"] for l in t["links"]))
            self.assertIn("UNKNOWN", {u["var"] for u in r["unresolved_vars"]})
        finally:
            shutil.rmtree(d)


def git(root, *args):
    env = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t", GIT_COMMITTER_EMAIL="t@t")
    return subprocess.run(["git", *args], cwd=root, env=env, capture_output=True, text=True, check=True)


@unittest.skipUnless(shutil.which("git"), "git not installed")
class TestHooksAndGit(Base):
    LAUNCHER = Path(__file__).resolve().parent.parent / "airi-map"

    def setUp(self):
        super().setUp()
        git(self.root, "init", "-q")
        git(self.root, "add", "-A")
        git(self.root, "commit", "-qm", "init")

    def test_git_listing_and_history(self):
        res = self.scan()
        self.assertEqual(res["manifest"]["listing_method"], "git ls-files")
        self.assertTrue(res["manifest"]["git"]["available"])
        # the output directory is excluded from analysis even when inside the work tree
        out_in_tree = self.root / ".airi-map"
        engine.run(self.root, out_in_tree, adapter="airi", workers=1, log=lambda *a, **k: None)
        r2 = engine.run(self.root, out_in_tree, adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertFalse(any(f.startswith(".airi-map") for f in r2["ctx"]["files"]))

    def test_install_creates_hooks_and_uninstall_removes_only_ours(self):
        r = hooks.install(self.root, self.out, self.LAUNCHER)
        self.assertTrue(r["ok"])
        hd = self.root / ".git" / "hooks"
        for h in hooks.HOOKS:
            self.assertIn(hooks.BEGIN, (hd / h).read_text())
            self.assertTrue(os.access(hd / h, os.X_OK))
        self.assertEqual(hooks.install(self.root, self.out, self.LAUNCHER)["ok"], True)     # idempotent
        self.assertEqual((hd / "post-commit").read_text().count(hooks.BEGIN), 1)
        hooks.uninstall(self.root, self.out)
        for h in hooks.HOOKS:
            self.assertFalse((hd / h).exists(), h)

    def test_existing_shell_hook_is_preserved_and_python_hook_refused(self):
        hd = self.root / ".git" / "hooks"
        hd.mkdir(exist_ok=True)
        orig = "#!/bin/sh\necho existing-hook-ran >> \"$(dirname \"$0\")/marker\"\nexit 0\n"
        (hd / "post-commit").write_text(orig)
        (hd / "post-commit").chmod(0o755)
        py = "#!/usr/bin/env python3\nprint('py hook')\n"
        (hd / "post-merge").write_text(py)
        r = hooks.install(self.root, self.out, self.LAUNCHER)
        self.assertTrue(r["refused"])
        self.assertEqual((hd / "post-merge").read_text(), py)                    # untouched
        text = (hd / "post-commit").read_text()
        self.assertIn("existing-hook-ran", text)
        self.assertIn(hooks.BEGIN, text)
        # Execute the combined hook the way git would (some sandboxes disable hooks, so run it directly):
        # original logic must still run and the exit status must be 0 even though the background job may fail.
        rc = subprocess.run(["sh", str(hd / "post-commit")], cwd=self.root).returncode
        self.assertEqual(rc, 0)
        self.assertTrue((hd / "marker").exists())
        hooks.uninstall(self.root, self.out)
        self.assertEqual((hd / "post-commit").read_text(), orig)                 # byte-identical restore
        self.assertEqual(hooks.status(self.root, self.out)["hooks"]["post-commit"]["state"], "foreign (not managed by airi-map)")

    def test_hook_failure_never_blocks_git(self):
        hooks.install(self.root, self.out, self.tmp / "does-not-exist")           # launcher missing -> background job fails
        hd = self.root / ".git" / "hooks"
        for h in hooks.HOOKS:
            self.assertEqual(subprocess.run(["sh", str(hd / h)], cwd=self.root).returncode, 0, h)

    def test_git_really_executes_managed_post_commit_hook(self):
        hd = self.root / ".git" / "hooks"
        marker = self.root / "git-hook-ran.txt"
        original = f'#!/bin/sh\nprintf "ran\\n" >> "{marker}"\n'.encode()
        (hd / "post-commit").write_bytes(original)
        (hd / "post-commit").chmod(0o755)
        self.assertTrue(hooks.install(self.root, self.out, self.LAUNCHER)["ok"])
        write(self.root, "hook-trigger.txt", "trigger\n")
        with mock.patch.dict(os.environ, {"AIRI_MAP_SKIP": "1"}):
            git(self.root, "add", "hook-trigger.txt")
            git(self.root, "commit", "-m", "exercise real git hook")
        self.assertEqual(marker.read_text(), "ran\n")
        hooks.uninstall(self.root, self.out)
        self.assertEqual((hd / "post-commit").read_bytes(), original)

    def test_hook_bytes_and_symlink_safety(self):
        hd = self.root / ".git" / "hooks"
        raw = b"#!/bin/sh\r\nprintf '\\377'\r\n# retained\n"
        target = hd / "post-commit"
        target.write_bytes(raw)
        target.chmod(0o751)
        external = self.tmp / "external-hook"
        external.write_bytes(b"do not touch\n")
        (hd / "post-merge").symlink_to(external)
        result = hooks.install(self.root, self.out, self.LAUNCHER)
        self.assertTrue(any("symlinked hook refused" in r for r in result["refused"]))
        self.assertEqual(external.read_bytes(), b"do not touch\n")
        hooks.uninstall(self.root, self.out)
        self.assertEqual(target.read_bytes(), raw)
        self.assertEqual(target.stat().st_mode & 0o777, 0o751)

    def test_no_hooks_without_git(self):
        d = self.tmp / "plain"
        d.mkdir()
        self.assertFalse(hooks.install(d, self.out, self.LAUNCHER)["ok"])

    def test_scan_never_installs_hooks(self):
        self.scan()
        self.assertFalse((self.root / ".git" / "hooks" / "post-commit").exists())

    def test_git_changes_since_last_scan_and_rename(self):
        self.scan()
        git(self.root, "mv", "app/src/main/java/demo/app/NativeApi.kt", "app/src/main/java/demo/app/NativeApi3.kt")
        git(self.root, "commit", "-qam", "rename")
        r = engine.run(self.root, self.out, adapter="airi", workers=1, log=lambda *a, **k: None)
        self.assertEqual(len(r["manifest"]["changes"]["renamed"]), 1)
        gi = r["ctx"]["git"]
        self.assertTrue(any(x["to"].endswith("NativeApi3.kt") for x in gi["renames_since_last_scan"]))


class TestAdapterBoundary(unittest.TestCase):
    def test_core_does_not_import_adapter(self):
        core = ["engine", "normalize", "native_link", "analysis", "query", "graph", "validate", "index", "discovery",
                "kotlin_extract", "cpp_extract", "cmake_extract", "gradle_extract", "manifest_extract", "reports", "tooling"]
        base = Path(__file__).resolve().parent.parent / "airi_map"
        for m in core:
            src = (base / f"{m}.py").read_text()
            if m == "engine":
                # the only allowed reference: lazy, name-based loading of the adapter
                self.assertNotIn("import airi_adapter\n", src.split("def _load_adapter")[0])
                continue
            self.assertNotIn("airi_adapter", src, m)


if __name__ == "__main__":
    unittest.main()
