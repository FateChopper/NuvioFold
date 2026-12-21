# SPDX-License-Identifier: GPL-3.0-only
"""Test the dock's actual shader branches and Kotlin uniform cache offline."""
import ast
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest


patch = Path(__file__).resolve().parents[1] / 'android' / 'liquid_nav.py'
# Read the injected literals without needing an upstream checkout or executing the patch.
pieces = [n.value for n in ast.walk(ast.parse(patch.read_text()))
          if isinstance(n, ast.Constant) and isinstance(n.value, str)]
shader, = [s for s in pieces if 'half4 main(float2 position)' in s]
optics, = [s for s in pieces if 'private class DockOptics(' in s]


class RimTest(unittest.TestCase):
    def test_only_rim_refracts_with_one_unsplit_sample(self):
        clear, classic = shader.split('if (clearMode > 0.5) {')[1].split('float bevel =', 1)
        self.assertEqual(clear.count('backdrop.eval('), 1)
        self.assertIn('backdrop.eval(position - refraction).rgb', clear)
        self.assertIn('smoothstep(0.0, 7.5 * density, depth)', clear)
        self.assertLess(clear.index('backdrop.eval('), clear.index('lens.xy'))
        self.assertIn('lens.z > 0.0 && lens.w > 0.0', clear)
        self.assertIn('return half4(', clear)
        self.assertEqual(classic.count('backdrop.eval('), 2)
        self.assertIn('split.b', classic)

    def test_each_injected_uniform_has_a_binding(self):
        names = set(re.findall(r'uniform float[234]? (\w+);', shader))
        bound = set(re.findall(r'setFloatUniform\("(\w+)"', '\n'.join(pieces)))
        inherited = {'resolution', 'density', 'outset', 'glowStrength'}
        self.assertEqual(names | inherited, bound)
        self.assertNotIn('clearMode', inherited)

    @unittest.skipUnless(shutil.which('kotlinc') and shutil.which('java'), 'JVM toolchain needed')
    def test_uniform_cache_invalidates_only_changed_values(self):
        source = """
private data class Size(val width: Float, val height: Float) {
    companion object { val Unspecified = Size(-1f, -1f) }
}
private class RuntimeShader {
    val writes = mutableMapOf<String, List<Float>>()
    fun setFloatUniform(name: String, vararg values: Float) {
        check(writes.put(name, values.toList()) == null)
    }
}
""" + optics[optics.index('private class DockOptics('):] + """
fun main() {
    val shader = RuntimeShader()
    val cache = DockOptics(shader)
    val size = Size(808f, 176f)
    cache.update(size, 2f, 24f, 1f, true)
    check(shader.writes.keys == setOf("resolution","density","outset","glowStrength","clearMode"))
    check(shader.writes["clearMode"] == listOf(1f))
    shader.writes.clear()
    repeat(120) { cache.update(size, 2f, 24f, 1f, true) }
    check(shader.writes.isEmpty())
    cache.update(size, 2f, 24f, 1f, false)
    check(shader.writes == mapOf("clearMode" to listOf(0f)))
    shader.writes.clear()
    cache.update(Size(850f, 190f), 3f, 36f, 1f, false)
    check(shader.writes == mapOf("resolution" to listOf(850f,190f),
        "density" to listOf(3f), "outset" to listOf(36f)))
    shader.writes.clear()
    cache.update(Size(850f, 190f), 3f, 36f, 0.5f, false)
    check(shader.writes == mapOf("glowStrength" to listOf(0.5f)))
}
"""
        with TemporaryDirectory() as tmp:
            kt, jar = Path(tmp)/'Rim.kt', Path(tmp)/'rim.jar'
            kt.write_text(source)
            subprocess.run(['kotlinc', str(kt), '-include-runtime', '-d', str(jar)], check=True)
            subprocess.run(['java', '-jar', str(jar)], check=True)


if __name__ == '__main__':
    unittest.main()
