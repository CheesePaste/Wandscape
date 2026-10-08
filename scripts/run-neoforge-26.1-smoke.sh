#!/bin/bash
# Runs an opt-in test mod in an isolated directory; no release or player saves are used.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/Library/Java/JavaVirtualMachines/zulu-25.jdk/Contents/Home}"
exec "${WANDSCAPE_SMOKE_PYTHON:-/Users/flamingo/myvenv/bin/python}" - "$@" <<'PY'
import datetime, fcntl, hashlib, json, os, pathlib, re, signal, subprocess, sys, time, uuid
import psutil

root = pathlib.Path.cwd()
lock = (root / 'build' / 'smoke-run.lock')
lock.parent.mkdir(exist_ok=True)
lock_file = lock.open('w')
fcntl.flock(lock_file, fcntl.LOCK_EX | fcntl.LOCK_NB)
arguments = sys.argv[1:]
server = '--server' in arguments
if server: arguments.remove('--server')
eula_source = pathlib.Path(os.environ['WANDSCAPE_SMOKE_EULA']).resolve() if server and os.environ.get('WANDSCAPE_SMOKE_EULA') else None
if server and (eula_source is None or not eula_source.is_file() or not re.search(r'^eula\s*=\s*true\s*$', eula_source.read_text(), re.M)):
    raise SystemExit('Server mode requires WANDSCAPE_SMOKE_EULA pointing to an existing accepted eula.txt; this runner does not accept terms.')
run_id = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ') + '-' + uuid.uuid4().hex[:8]
base = root / 'build' / 'smoke-evidence' / run_id
base.mkdir(parents=True)
revision = subprocess.check_output(['git', 'rev-parse', 'HEAD'], text=True).strip()
source_paths = [root / 'build.gradle', root / 'gradle.properties', root / 'scripts' / 'run-neoforge-26.1-smoke.sh', *sorted((root / 'src' / 'main').rglob('*')), *sorted((root / 'src' / 'smoke').rglob('*'))]
source_hashes = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest() for p in source_paths if p.is_file()}
(base / 'inputs.json').write_text(json.dumps({'runId': run_id, 'revision': revision, 'sources': source_hashes,
    'runtime': 'dedicated-server' if server else 'client',
    'existingEula': None if eula_source is None else {'path': str(eula_source), 'sha256': hashlib.sha256(eula_source.read_bytes()).hexdigest()}}, indent=2))

def terminate_fixture():
    # Gradle's reusable daemon may own the game process, outside the wrapper's process group.
    vm_args = '@' + str(root / 'build' / 'moddev' / ('smokeServerRunVmArgs.txt' if server else 'smokeClientRunVmArgs.txt'))
    for candidate in psutil.process_iter(['pid', 'name', 'cmdline']):
        try:
            if vm_args in (candidate.info['cmdline'] or []) and 'java' in candidate.info['name'] and vm_args in candidate.cmdline():
                candidate.terminate()
                try: candidate.wait(timeout=10)
                except psutil.TimeoutExpired:
                    if vm_args in candidate.cmdline(): candidate.kill()
        except (psutil.NoSuchProcess, psutil.AccessDenied): pass

def run(mode):
    evidence = base / mode
    evidence.mkdir()
    game = base / ('negative-game' if mode == 'negative' else 'world-game')
    game.mkdir(exist_ok=True)
    if server:
        (game / 'eula.txt').write_bytes(eula_source.read_bytes())
        flat = json.dumps({'layers': [{'height': 1, 'block': 'minecraft:bedrock'}, {'height': 2, 'block': 'minecraft:dirt'}, {'height': 1, 'block': 'minecraft:grass_block'}], 'biome': 'minecraft:plains'})
        (game / 'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\nonline-mode=true\nlevel-name=fixture\nlevel-seed=2612\nlevel-type=minecraft:flat\ngenerator-settings=' + flat + '\ngenerate-structures=false\nview-distance=3\nsimulation-distance=3\nmax-players=1\nenable-rcon=false\nenable-query=false\npause-when-empty-seconds=0\n')
    # Avoid the onboarding overlay; this setting is confined to the throwaway run directory.
    (game / 'options.txt').write_text('onboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:4\nsimulationDistance:4\nguiScale:2\nmaxFps:60\nmusic:0.0\n')
    command = ['./gradlew', '--console=plain', '-PwandscapeSmoke',
               '-PsmokeRunId=' + run_id, '-PsmokeMode=' + mode,
               '-PsmokeGameDir=' + str(game), '-PsmokeEvidence=' + str(evidence),
               '-PsmokeSource=' + revision, 'runSmokeServer' if server else 'runSmokeClient']
    frozen = None
    if server and any(value in arguments for value in ('gather-synthesize-shortage', 'work-controls')):
        # Compile and prepare first. The actual game launch excludes these producers,
        # and every class/resource/runtime JAR is hashed on both sides of execution.
        init = evidence / 'freeze-runtime.gradle'
        classpath_file = evidence / 'runtime-classpath.txt'
        init.write_text('gradle.projectsEvaluated { rootProject.tasks.register("freezeSmokeInputs") {\n'
                        'dependsOn "prepareSmokeServerRun", "smokeClasses"\n'
                        'doLast { rootProject.file(' + json.dumps(str(classpath_file)) + ').text = '
                        'rootProject.tasks.named("runSmokeServer").get().classpathProvider.files.collect { it.absolutePath }.join("\\n") }\n'
                        '} }\n')
        with (evidence / 'prepare.log').open('w') as log:
            prepared = subprocess.run(command[:-1] + ['--no-configuration-cache', '--init-script', str(init), 'freezeSmokeInputs'], stdout=log, stderr=subprocess.STDOUT, timeout=420)
        if prepared.returncode:
            raise AssertionError('Smoke preparation failed; inspect ' + str(evidence / 'prepare.log'))
        runtime_paths = {pathlib.Path(line) for line in classpath_file.read_text().splitlines()}
        runtime_jars = {p for p in runtime_paths if p.is_file() and p.suffix == '.jar'}
        if not runtime_jars or any(not p.exists() for p in runtime_paths):
            raise AssertionError('Prepared runtime classpath must contain existing runtime JARs')
        frozen_paths = {p for p in runtime_paths if p.is_file()}
        for folder in (root / 'build/classes/java', root / 'build/resources', root / 'build/moddev'):
            frozen_paths.update(p for p in folder.rglob('*') if p.is_file())
        frozen = {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(frozen_paths)}
        (evidence / 'frozen-runtime-inputs.json').write_text(json.dumps({'runId': run_id, 'mode': mode, 'runtimeJarCount': len(runtime_jars), 'runtimeClasspathSource': 'RunGameTask.classpathProvider', 'artifacts': frozen}, indent=2))
        for task in ('prepareSmokeServerRun', 'compileJava', 'processResources', 'compileSmokeJava', 'processSmokeResources', 'generateModMetadata', 'createMinecraftArtifacts', 'downloadAssets'):
            command.extend(['-x', task])
    print('Running', mode, 'evidence:', evidence, flush=True)
    started = time.monotonic()
    with (evidence / 'process.log').open('w') as log:
        process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
        try:
            exit_code = process.wait(timeout=420)
        except subprocess.TimeoutExpired:
            terminate_fixture()
            os.killpg(process.pid, signal.SIGTERM)
            try: process.wait(timeout=10)
            except subprocess.TimeoutExpired: os.killpg(process.pid, signal.SIGKILL); process.wait()
            exit_code = -999
    result_path = evidence / 'result.json'
    report = json.loads(result_path.read_text()) if result_path.exists() else {}
    assertion_failure = any(a.get('passed') is False for a in report.get('assertions', []))
    exact_negative = (mode == 'negative' and report.get('status') == 'FAIL' and assertion_failure
                      and report.get('assertions', [{}])[-1].get('name') == 'intentional negative control'
                      and (server or (evidence / 'negative-title.png').is_file()))
    passed = (exit_code == 0 and report.get('runId') == run_id and report.get('mode') == mode
              and ((exact_negative) if mode == 'negative' else
                   report.get('status') == 'PASS' and not assertion_failure and len(report.get('assertions', [])) >= 9
                   and (server or ((evidence / 'world.png').is_file() and (evidence / 'preview.png').is_file()))))
    outcome = {'mode': mode, 'processExit': exit_code, 'resultAccepted': passed, 'expectedStatus': 'FAIL' if mode == 'negative' else 'PASS',
               'controlledFailureDetected': exact_negative, 'durationSeconds': round(time.monotonic() - started, 2)}
    if frozen is not None:
        unchanged = all(pathlib.Path(p).is_file() and hashlib.sha256(pathlib.Path(p).read_bytes()).hexdigest() == digest for p, digest in frozen.items())
        outcome['frozenRuntimeUnchanged'] = unchanged
        passed = passed and unchanged
        outcome['resultAccepted'] = passed
    (evidence / 'runner.json').write_text(json.dumps(outcome, indent=2))
    print(json.dumps(outcome), flush=True)
    return passed

modes = ['negative', 'create', 'reload']
if arguments:
    if arguments[0] not in ('negative', 'create', 'gather', 'gather-synthesize', 'gather-synthesize-shortage', 'work-controls') or ((arguments[0].startswith('gather') or arguments[0] == 'work-controls') and not server): raise SystemExit('Argument must be negative, create, --server gather, --server gather-synthesize, or --server gather-synthesize-shortage, or --server work-controls; omit to run the complete sequence')
    modes = ['negative', arguments[0]] if arguments[0] in ('gather-synthesize-shortage', 'work-controls') else [arguments[0]]
passed = True
try:
    for mode in modes:
        if not run(mode): passed = False; break
finally:
    outputs = [root / 'build' / 'classes' / 'java', root / 'build' / 'resources', root / 'build' / 'moddev' / 'artifacts']
    compiled = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
                for directory in outputs for p in sorted(directory.rglob('*')) if p.is_file()}
    unchanged = all(p.is_file() and hashlib.sha256(p.read_bytes()).hexdigest() == source_hashes[str(p.relative_to(root))]
                    for p in source_paths if str(p.relative_to(root)) in source_hashes)
    passed = passed and unchanged
    (base / 'compiled-artifacts.json').write_text(json.dumps({'runId': run_id, 'sourceUnchangedDuringRun': unchanged, 'artifacts': compiled}, indent=2))
    artifacts = {str(p.relative_to(base)): hashlib.sha256(p.read_bytes()).hexdigest()
                 for p in sorted(base.rglob('*')) if p.is_file() and p.name != 'artifacts.json'}
    (base / 'artifacts.json').write_text(json.dumps({'runId': run_id, 'artifacts': artifacts}, indent=2))
    print('Evidence:', base, flush=True)
raise SystemExit(0 if passed else 1)
PY
