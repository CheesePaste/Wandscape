#!/usr/bin/env python3
"""Independently audit the saved NBT and raw JSONL from the shortage smoke."""
import gzip
import hashlib
import json
import pathlib
import struct
import sys
import uuid

base = pathlib.Path(sys.argv[1]).resolve()
phase = base / 'gather-synthesize-shortage'
result = json.loads((phase / 'result.json').read_text())
bank_path = base / 'world-game/fixture/dimensions/minecraft/overworld/data/wandscape/wandscape_colony_items.dat'
raw = gzip.decompress(bank_path.read_bytes())
offset = 0


def number(fmt):
    global offset
    size = struct.calcsize('>' + fmt)
    value = struct.unpack_from('>' + fmt, raw, offset)[0]
    offset += size
    return value


def text():
    global offset
    size = number('H')
    value = raw[offset:offset + size].decode('utf-8')
    offset += size
    return value


def payload(kind):
    global offset
    if kind in (1, 2, 3, 4, 5, 6):
        return number({1: 'b', 2: 'h', 3: 'i', 4: 'q', 5: 'f', 6: 'd'}[kind])
    if kind == 7:
        size = number('i')
        value = list(raw[offset:offset + size])
        offset += size
        return value
    if kind == 8:
        return text()
    if kind == 9:
        child, size = number('B'), number('i')
        return [payload(child) for _ in range(size)]
    if kind == 10:
        fields = {}
        while True:
            child = number('B')
            if child == 0:
                return fields
            key = text()
            fields[key] = payload(child)
    if kind in (11, 12):
        return [number('i' if kind == 11 else 'q') for _ in range(number('i'))]
    raise ValueError('Unsupported NBT tag ' + str(kind))


kind, root_name = number('B'), text()
nbt = payload(kind)
assert offset == len(raw), 'Trailing NBT bytes'
entries = nbt['data']['colonies']
assert len(entries) == 1, 'Unexpected extra colony bank'
entry = entries[0]
colony = str(uuid.UUID(bytes=struct.pack('>4I', *(part & 0xffffffff for part in entry['colony_id']))))
assert colony == result['observed']['gatherSource']['colonyId'], 'Saved bank belongs to another colony'
elements = {e['type']: e['amount'] for e in entry['elements']}
items = {e['key']: e['count'] for e in entry['items']}
assert elements == {'WOOD': 4} and items == {'minecraft:oak_log': 7}, 'Independent saved bank disagrees'
assert not nbt['data'].get('seeded'), 'Starter gift was seeded'

traces = {}
for name in ('gather-trace.jsonl', 'synthesize-trace.jsonl', 'warehouse-mutations.jsonl'):
    traces[name] = [json.loads(line) for line in (phase / name).read_text().splitlines()]
for name in ('gather-trace.jsonl', 'synthesize-trace.jsonl'):
    rows = traces[name]
    assert [row['tick'] for row in rows] == list(range(rows[0]['tick'], rows[-1]['tick'] + 1)), 'Missing actual tick samples'
    assert all(row['tick'] == row['worldTime'] for row in rows), 'Unexpected tick/world clock mapping'
events = traces['warehouse-mutations.jsonl']
assert [(e['origin'], e['resource'], e['delta']) for e in events] == [
    ('fixture_external_consumer', 'wood', -56), ('fixture_external_restock', 'wood', 56),
    ('production', 'wood', -56), ('production', 'minecraft:oak_log', 7)]
assert 60 + sum(e['delta'] for e in events if e['resource'] == 'wood') == elements['WOOD']
assert sum(e['delta'] for e in events if e['resource'] == 'minecraft:oak_log') == items['minecraft:oak_log']
transitions = []
previous = None
for row in traces['synthesize-trace.jsonl']:
    signature = tuple(row[key] for key in ('taskState', 'channelEpoch', 'taskStepIndex', 'assignedNpcId', 'workerGlobalTaskId'))
    if signature != previous:
        transitions.append(row)
        previous = signature
assert result['status'] == 'PASS' and all(item['passed'] for item in result['assertions'])
for mode in ('negative', 'gather-synthesize-shortage'):
    runner = json.loads((base / mode / 'runner.json').read_text())
    assert runner['resultAccepted'] and runner['frozenRuntimeUnchanged']
    if mode == 'negative':
        assert runner['controlledFailureDetected']
compiled = json.loads((base / 'compiled-artifacts.json').read_text())
assert compiled['sourceUnchangedDuringRun']
frozen_inputs = {mode: json.loads((base / mode / 'frozen-runtime-inputs.json').read_text())
                 for mode in ('negative', 'gather-synthesize-shortage')}
frozen_counts = {mode: len(data['artifacts']) for mode, data in frozen_inputs.items()}
for data in frozen_inputs.values():
    assert data['runtimeJarCount'] > 0 and data['runtimeClasspathSource'] == 'RunGameTask.classpathProvider'
# The second phase intentionally replaces the shared VM/program argument files.
# Independently rehash the final phase; each earlier phase has its own recorded pre/post check.
final_frozen = frozen_inputs['gather-synthesize-shortage']['artifacts']
assert all(pathlib.Path(path).is_file() and hashlib.sha256(pathlib.Path(path).read_bytes()).hexdigest() == digest
           for path, digest in final_frozen.items()), 'Final runtime artifact hash changed after run'
root = pathlib.Path(__file__).resolve().parent.parent
inputs = json.loads((base / 'inputs.json').read_text())
assert all((root / path).is_file() and hashlib.sha256((root / path).read_bytes()).hexdigest() == digest
           for path, digest in inputs['sources'].items()), 'Source hash changed after run'
assert all((root / path).is_file() and hashlib.sha256((root / path).read_bytes()).hexdigest() == digest
           for path, digest in compiled['artifacts'].items()), 'Compiled artifact hash changed after run'
report = {'runId': result['runId'], 'status': 'PASS', 'assertions': len(result['assertions']),
          'savedBank': {'path': str(bank_path), 'sha256': hashlib.sha256(bank_path.read_bytes()).hexdigest(),
                        'colonyId': colony, 'elements': elements, 'items': items, 'starterSeeded': False},
          'traceCounts': {name: len(rows) for name, rows in traces.items()}, 'taskTransitions': transitions,
          'recovery': result['observed']['shortageRecoveryResult'], 'frozenRuntimeCounts': frozen_counts,
          'runtimeJarCounts': {mode: data['runtimeJarCount'] for mode, data in frozen_inputs.items()},
          'independentlyRehashedFinalRuntime': True, 'independentlyRehashedSourcesAndCompiled': True,
          'sourceCount': len(json.loads((base / 'inputs.json').read_text())['sources']),
          'compiledArtifactCount': len(compiled['artifacts']),
          'receiptBoundary': 'Wandscape task completion and bank NBT; no CompCore/DLC durable command receipt was created',
          'auditScriptSha256': hashlib.sha256(pathlib.Path(__file__).read_bytes()).hexdigest()}
(base / 'independent-audit.json').write_text(json.dumps(report, indent=2) + '\n')
(base / 'independent-bank-nbt.json').write_text(json.dumps({'rootName': root_name, 'root': nbt}, indent=2) + '\n')
print(json.dumps({'runId': report['runId'], 'status': report['status'], 'assertions': report['assertions'],
                  'traceCounts': report['traceCounts'], 'taskTransitionTicks': [row['tick'] for row in transitions],
                  'frozenRuntimeCounts': frozen_counts, 'sourceCount': report['sourceCount'],
                  'compiledArtifactCount': report['compiledArtifactCount']}, indent=2))
