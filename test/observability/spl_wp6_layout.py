"""WP-6 migration audit. Run from any directory in a Git checkout."""
import argparse
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
MODULE = Path('demo/mobile-bank-spring-ai')
SPRING = ROOT / MODULE
MOVED = ['src', 'pom.xml', 'pom_feature_memory.xml', 'skills', '.mvn',
         'mobile-bank-memory-starter', 'config/application-local.example.yml',
         'config/bank-routing-registry.yml']
BASE = '69888963350818b2f49bca62feafad89cd5a3a2b'


def audit_tree():
    entries = subprocess.check_output(
        ['git', 'ls-tree', '-r', '--name-only', '-z', BASE, '--', *MOVED, 'mvnw', 'mvnw.cmd'],
        cwd=ROOT).decode().strip('\0').split('\0')
    products = ROOT / 'demo/shared/bank-products'
    for path in entries:
        locations = [SPRING / path]
        if path.startswith('src/main/java/com/mobileagent/app/'):
            locations.append(products / path)
        assert sum(p.is_file() for p in locations) == 1, path
    shared = ROOT / 'demo/shared/native-turn-cohort/src/main/java'
    assert (shared / 'com/mobilebank/cohort/NativeTurnRoster.java').is_file()
    for module in [SPRING, ROOT / 'demo/mobile-bank-jiuwen-java/adapter/workflow-bank']:
        sources = ET.parse(module / 'pom.xml').findall('.//{*}sources/{*}source')
        paths = [Path(node.text.replace('${project.basedir}', str(module))).resolve() for node in sources]
        assert paths.count(shared) == 1, module
        assert paths.count(products / 'src/main/java') == 1, module
    for path in MOVED:
        assert not (ROOT / path).exists(), path
    for path in ['mvnw', 'mvnw.cmd']:
        assert MODULE.as_posix() in (ROOT / path).read_text().replace('\\', '/')
    print('relocated', len(entries), 'tracked files')


def audit_catalog():
    script = Path('scripts/observability/sync-metric-catalog.py')
    resource = Path('src/main/resources/observability/metric-catalog-v1.yaml')
    with tempfile.TemporaryDirectory() as parent:
        copy = Path(parent) / 'checkout'
        for relative in (script, MODULE / resource, Path('observability/backend') / resource):
            dest = copy / relative
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes((ROOT / relative).read_bytes())
        for mode, expected in [('check', 0), ('check', 1), ('sync', 0), ('check', 0)]:
            if expected:
                with (copy / MODULE / resource).open('ab') as out:
                    out.write(b'\n')
            result = subprocess.run(['python', str(copy / script), '--' + mode], cwd=parent)
            assert result.returncode == expected, (mode, result.returncode)


def audit_jiuwen(jar=None):
    adapter = ROOT / 'demo/mobile-bank-jiuwen-java/adapter'
    prompts = ('prompts/l0-domain-rules.st', 'prompts/l1-intention-rules.st')
    for module, resource, inputs in (
            ('workflow-bank', 'resources', prompts),
            ('business-result', 'java', ('com/mobileagent/app/observability/HandoffKeyword.java',))):
        base = adapter / module
        pom = ET.parse(base / 'pom.xml')
        for name in inputs:
            sources = [node.findtext('{*}directory') for node in pom.findall('.//{*}resource')
                       if name in [entry.text for entry in node.findall('{*}includes/{*}include')]]
            assert len(sources) == 1, (module, name, sources)
            actual = Path(sources[0].replace('${project.basedir}', str(base))) / name
            assert actual.resolve(strict=True) == (SPRING / 'src/main' / resource / name).resolve(strict=True)
    if jar:
        with ZipFile(jar) as app:
            for name in prompts:
                source = (SPRING / 'src/main/resources' / name).read_text(encoding='utf-8')
                assert app.read('BOOT-INF/classes/' + name).decode().replace('\r\n', '\n') == source, name
        print('Workflow Bank', sha256(jar.read_bytes()).hexdigest())


def audit_jar(starter_jar=None):
    starter = 'mobile-bank-memory-starter-1.0.0-SNAPSHOT.jar'
    jar = SPRING / 'target/mobile-ai-demo-0.0.1-SNAPSHOT.jar'
    with ZipFile(jar) as app:
        source = starter_jar or SPRING / 'mobile-bank-memory-starter/target' / starter
        assert app.read('BOOT-INF/lib/' + starter) == source.read_bytes()
        for name in ('application.yml', 'observability/metric-catalog-v1.yaml',
                     'observability/redaction-policy-v1.yaml'):
            assert app.read('BOOT-INF/classes/' + name) == (SPRING / 'src/main/resources' / name).read_bytes()
        assert not any(name.endswith('/application-local.yml') for name in app.namelist())
    print('Spring', sha256(jar.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--jar', action='store_true')
    parser.add_argument('--workflow-jar', type=Path)
    parser.add_argument('--starter-jar', type=Path, help='Source-built starter from the current Maven repository')
    args = parser.parse_args()
    audit_tree()
    audit_jiuwen(args.workflow_jar)
    audit_catalog()
    if args.jar:
        audit_jar(args.starter_jar)
