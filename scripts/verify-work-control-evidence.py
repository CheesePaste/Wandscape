#!/usr/bin/env python3
"""Independently verify raw control traces and actual saved NBT/region files."""
import gzip
import hashlib
import json
import pathlib
import struct
import sys
import uuid
import zlib


class Nbt:
    def __init__(self, data): self.data, self.offset = data, 0
    def number(self, fmt):
        size = struct.calcsize('>' + fmt)
        value = struct.unpack_from('>' + fmt, self.data, self.offset)[0]
        self.offset += size
        return value
    def text(self):
        size = self.number('H'); value = self.data[self.offset:self.offset + size].decode('utf-8'); self.offset += size
        return value
    def payload(self, kind):
        if kind in (1, 2, 3, 4, 5, 6): return self.number({1:'b', 2:'h', 3:'i', 4:'q', 5:'f', 6:'d'}[kind])
        if kind == 7:
            size = self.number('i'); value = list(self.data[self.offset:self.offset + size]); self.offset += size; return value
        if kind == 8: return self.text()
        if kind == 9:
            child, size = self.number('B'), self.number('i'); return [self.payload(child) for _ in range(size)]
        if kind == 10:
            fields = {}
            while True:
                child = self.number('B')
                if child == 0: return fields
                key = self.text(); fields[key] = self.payload(child)
        if kind in (11, 12): return [self.number('i' if kind == 11 else 'q') for _ in range(self.number('i'))]
        raise ValueError('Unsupported NBT tag ' + str(kind))
    def root(self):
        kind, name = self.number('B'), self.text(); result = self.payload(kind)
        assert self.offset == len(self.data), 'Trailing NBT bytes'
        return result


def read_dat(path): return Nbt(gzip.decompress(path.read_bytes())).root()
def identifier(parts): return str(uuid.UUID(bytes=struct.pack('>4I', *(p & 0xffffffff for p in parts))))
def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()
def lines(path): return [json.loads(line) for line in path.read_text().splitlines()]
def check_hashes(root, hashes):
    assert all((root / path).is_file() and sha(root / path) == digest for path, digest in hashes.items()), 'Hash mismatch'


def region_chunks(root, folder):
    chunks = []
    for path in root.rglob(folder + '/*.mca'):
        data = path.read_bytes()
        for index in range(1024):
            sector = int.from_bytes(data[index * 4:index * 4 + 3], 'big')
            if not sector: continue
            offset = sector * 4096
            length = struct.unpack_from('>I', data, offset)[0]
            method = data[offset + 4]
            assert method < 128, 'External chunk not handled by this bounded fixture auditor'
            payload = data[offset + 5:offset + 4 + length]
            if method == 1: payload = gzip.decompress(payload)
            elif method == 2: payload = zlib.decompress(payload)
            elif method != 3: raise AssertionError('Unsupported region compression: ' + str(method))
            nbt = Nbt(payload).root()
            chunks.append((path, nbt))
    return chunks


def region_entities(root):
    return [(path, entity) for path, chunk in region_chunks(root, 'entities') for entity in chunk.get('Entities', [])]


def saved_block(root, x, y, z):
    chunk = next(chunk for _, chunk in region_chunks(root, 'region') if chunk.get('xPos') == x // 16 and chunk.get('zPos') == z // 16)
    section = next(section for section in chunk['sections'] if section['Y'] == y // 16)
    states = section['block_states']; palette = states['palette']
    if len(palette) == 1: return palette[0]
    bits = max(4, (len(palette) - 1).bit_length()); per_long = 64 // bits
    position = (y % 16) * 256 + (z % 16) * 16 + x % 16
    packed = states['data'][position // per_long] & ((1 << 64) - 1)
    index = (packed >> ((position % per_long) * bits)) & ((1 << bits) - 1)
    return palette[index]


base = pathlib.Path(sys.argv[1]).resolve(); phase_dir = base / 'work-controls'; root = pathlib.Path(__file__).resolve().parent.parent
result = json.loads((phase_dir / 'result.json').read_text()); assert result['status'] == 'PASS'
assert all(a['passed'] for a in result['assertions'])
fixture = result['observed']['controlFixture']; phases = {p['phase']: p for p in result['observed']['controlPhases']}
trace = lines(phase_dir / 'control-trace.jsonl'); events = lines(phase_dir / 'control-bank-events.jsonl'); completions = lines(phase_dir / 'task-completed.jsonl')
assert [r['tick'] for r in trace] == list(range(trace[0]['tick'], trace[-1]['tick'] + 1))
assert all(r['tick'] == r['worldTime'] and r['normalAi'] for r in trace)
assert events[0]['origin'] == 'fixture_initial_funding' and events[0]['delta'] == 224
assert len(events) == 7 and len(completions) == 3
for name in ['navigation_move', 'follow_resume', 'pattern_damage']:
    p = phases[name]; relevant = [e for e in events if e['phase'] == name]
    assert [(e['origin'], e['resource'], e['delta']) for e in relevant] == [('production', 'WOOD', -56), ('production', 'minecraft:oak_log', 7)]
    assert all(e['tick'] == p['completedTick'] for e in relevant)
    assert [e['taskId'] for e in completions if e['taskId'] == p['taskId']] == [p['taskId']]
assert all(e['taskId'] != phases['demolish']['taskId'] for e in completions)
assert all(e['phase'] != 'demolish' for e in events)
assert phases['navigation_move']['completion']['horizontalDistanceSquared'] > 25
assert phases['navigation_move']['navigationSamples'] > 0 and phases['navigation_move']['travelBeforeChannel'] > 2
nav_rows = [r for r in trace if r['phase'] == 'navigation_move' and r['tick'] <= phases['navigation_move']['startedTick']]
assert any(r['navigationMode'] == 'PATHFINDING' for r in nav_rows)
assert all(r['navigationMode'] in (None, 'IDLE', 'PATHFINDING') for r in nav_rows)
max_navigation_step = max(sum((b-a)**2 for a,b in zip(p['workerPosition'], q['workerPosition']))**0.5 for p,q in zip(nav_rows,nav_rows[1:]))
assert max_navigation_step < 1, 'Initial approach contained a discontinuous relocation'
assert phases['follow_resume']['resumedDurationTicks'] == phases['follow_resume']['pausedRemaining'] > 0
assert phases['demolish']['completion']['taskStep'] == 0
assert phases['demolish']['completion']['remaining'] > 0

saved_reports = {}
expected = {'navigation_move':(168,7), 'paused':(168,7), 'follow_resume':(112,14), 'pattern_damage':(56,21), 'demolish':(56,21), 'final':(56,21)}
for name, (wood, oak) in expected.items():
    save = base / 'world-game/fixture' if name == 'final' else phase_dir / 'saved' / name
    folder = save / 'dimensions/minecraft/overworld/data/wandscape'
    bank_file = folder / 'wandscape_colony_items.dat'; bank = read_dat(bank_file)['data']
    entries = bank['colonies']; assert len(entries) == 1
    entry = entries[0]; assert identifier(entry['colony_id']) == fixture['colonyId']
    assert {e['type']: e['amount'] for e in entry['elements']} == {'WOOD':wood}
    assert {i['key']: i['count'] for i in entry['items']} == {'minecraft:oak_log':oak}
    assert not bank.get('seeded')
    task_file = folder / 'wandscape_tasks.dat'; tasks = read_dat(task_file)['data']
    building_file = folder / 'wandscape_buildings.dat'; buildings = read_dat(building_file)['data']
    if name == 'paused':
        task = next(t for t in tasks['tasks'] if t['id'] == phases['follow_resume']['taskId'])
        assert task['chan_rem'] == phases['follow_resume']['pausedRemaining']
        assert task['step'] == 0 and task['state'] == 'PENDING_ASSIGN'
        assert identifier(task['bid']) == fixture['stationId'] and task['head'] == 1
    if name in ('demolish', 'final'):
        assert all(t['id'] != phases['demolish']['taskId'] for t in tasks['tasks']), 'Cancelled task persisted as live work'
    matches = [(p,e) for p,e in region_entities(save) if 'UUID' in e and identifier(e['UUID']) == fixture['workerUuid']]
    assert len(matches) == 1, 'Actual saved worker not found exactly once: ' + name
    entity_file, entity = matches[0]
    assert entity.get('FollowMode', 0) == (1 if name in ('paused','demolish','final') else 0), 'Saved follow state differs'
    damage_coordinates = [int(part.strip()) for part in phases['pattern_damage']['damagedPosition'].split(',')]
    block = saved_block(save, *damage_coordinates)
    assert (block['Name'] == 'minecraft:air') == (name in ('pattern_damage', 'demolish', 'final')), 'Saved physical block disagrees with damage stage'
    station = next(b for b in buildings['buildings'] if identifier(b['id']) == fixture['stationId'])
    assert station['intact'] == (0 if name in ('demolish','final') else 1)
    if name in ('demolish','final'):
        assert len(station['queue']) == 1 and station['queue'][0]['blueprint'] == 'build:demolish_structure'
    report = {'physicalPatternBlock':block, 'wood':wood, 'oakLogs':oak, 'starterSeeded':False, 'bankSha256':sha(bank_file),
              'tasks':tasks, 'taskNbtSha256':sha(task_file), 'buildings':buildings, 'buildingNbtSha256':sha(building_file),
              'worker':entity, 'entityRegionSha256':sha(entity_file)}
    saved_reports[name] = report

assert 224 + sum(e['delta'] for e in events[1:] if e['resource'] == 'WOOD') == 56
assert sum(e['delta'] for e in events if e['resource'] == 'minecraft:oak_log') == 21
for mode in ['negative','work-controls']:
    runner = json.loads((base / mode / 'runner.json').read_text())
    frozen = json.loads((base / mode / 'frozen-runtime-inputs.json').read_text())
    assert runner['resultAccepted'] and runner['frozenRuntimeUnchanged']
    assert frozen['runtimeJarCount'] > 0 and frozen['runtimeClasspathSource'] == 'RunGameTask.classpathProvider'
    if mode == 'negative': assert runner['controlledFailureDetected']
    else: check_hashes(pathlib.Path('/'), frozen['artifacts'])
inputs = json.loads((base / 'inputs.json').read_text()); check_hashes(root, inputs['sources'])
compiled = json.loads((base / 'compiled-artifacts.json').read_text()); assert compiled['sourceUnchangedDuringRun']; check_hashes(root, compiled['artifacts'])
summary = {'runId':result['runId'], 'status':'PASS', 'assertions':len(result['assertions']), 'traceRows':len(trace), 'bankEvents':len(events), 'taskCompletedEvents':len(completions),
           'maxObservedInitialNavigationStep':max_navigation_step, 'initialApproachHadOnlyPathfinding':True,
           'independentSnapshots':list(saved_reports), 'sourceFiles':len(inputs['sources']), 'compiledArtifacts':len(compiled['artifacts']),
           'runtimeJars':frozen['runtimeJarCount'], 'frozenRuntimeInputs':len(frozen['artifacts']), 'hashesIndependentlyRechecked':True,
           'reloadVerified':False, 'receiptBoundary':'W bank/tasks/NPC persisted NBT only; no CC/DLC durable receipt', 'auditScriptSha256':sha(pathlib.Path(__file__))}
(base / 'independent-control-audit.json').write_text(json.dumps(summary,indent=2)+'\n')
(base / 'independent-control-nbt.json').write_text(json.dumps(saved_reports,indent=2)+'\n')
print(json.dumps(summary,indent=2))
