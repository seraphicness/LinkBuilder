"""Writes mod/src/main/resources/assets/linkbuilder/mcp/actions.json: every server action with the arguments its
handler reads, found by reading the plugin's source. The MCP tool describe_action serves it to AI clients.
Run again after changing actions:  python tools/action_docs.py
"""
import json, os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'paper', 'src', 'main', 'java')
OUT = os.path.join(ROOT, 'mod', 'src', 'main', 'resources', 'assets', 'linkbuilder', 'mcp', 'actions.json')

files = {}
for d, _, fs in os.walk(SRC):
    for f in fs:
        if f.endswith('.java'):
            files[os.path.join(d, f)] = open(os.path.join(d, f), encoding='utf8').read()


def block(text, start):
    """The text from the brace at start to its partner."""
    depth, i, q = 0, start, None
    while i < len(text):
        ch = text[i]
        if q:
            if ch == '\\':
                i += 1
            elif ch == q:
                q = None
        elif ch in '"\'':
            q = ch
        elif ch == '{':
            depth += 1
        elif ch == '}':
            depth -= 1
            if depth == 0:
                return text[start:i + 1]
        i += 1
    return text[start:]


def lambda_body(text, at):
    """Body of a lambda that starts at `at` (just after '->')."""
    s = text[at:].lstrip()
    off = at + len(text[at:]) - len(s)
    if s.startswith('{'):
        return block(text, off)
    depth, i = 0, off
    while i < len(text):
        if text[i] == '(':
            depth += 1
        elif text[i] == ')':
            if depth == 0:
                return text[off:i]
            depth -= 1
        i += 1
    return text[off:]


METHOD = r'(?:(?:public|private|protected|static|final|synchronized)\s+)*[\w<>\[\],.? ]+\s+%s\s*\([^;{]*?\)\s*(?:throws[\w ,.]+)?\{'


def methods(name, prefer, owner):
    """Methods called name: in the same file, or in the class the call names (ed. = Editor)."""
    if owner is None:
        order = [prefer]
    else:
        cls = 'Editor' if owner == 'ed' else owner
        order = [f for f in files if os.path.basename(f) == cls + '.java']
    out = []
    for f in order:
        for m in re.finditer(METHOD % re.escape(name), files[f]):
            out.append(block(files[f], m.end() - 1))
    return out


GET = re.compile(r'\b(?:c|ctx|wc|w|context)\.args\(\)\.(require|string|integer|decimal|bool|has|points|blockPos)\((?:"(\w+)")?(?:,\s*([^()]*(?:\([^()]*\))?[^()]*))?\)'
                 r'|\b(?:a|args|aa)\.(require|string|integer|decimal|bool|has|points|blockPos)\((?:"(\w+)")?(?:,\s*([^()]*(?:\([^()]*\))?[^()]*))?\)')
CALL = re.compile(r'(?<![\w.])(?:(ed|[A-Z]\w+)\.)?(\w+)\((?:[\w.]+,\s*)?(?:c|ctx|wc)\b[,)]')
POS = re.compile(r'(?:args\(\)|\ba|\bargs)\.blockPos\((null\))?')
TYPES = {'require': 'string', 'string': 'string', 'integer': 'integer', 'decimal': 'number', 'bool': 'boolean', 'points': 'points "x,y,z;x,y,z;…"', 'has': 'flag'}
SKIP = {'main', 'guard', 'offMain', 'apply', 'record', 'reply', 'listing', 'fail', 'ok', 'session', 'player', 'world', 'submit', 'equals', 'of', 'put', 'add'}


def scan(body, prefer, args, seen, depth):
    for m in GET.finditer(body):
        kind = m.group(1) or m.group(4)
        key = m.group(2) or m.group(5)
        default = (m.group(3) or m.group(6) or '').strip()
        if kind == 'blockPos':
            continue
        if not key:
            continue
        cur = args.setdefault(key, {'type': TYPES[kind]})
        if kind == 'require' and not re.search(r'has\("%s"\)' % key, body):
            cur['required'] = True
        elif kind != 'has' and default and 'default' not in cur:
            cur['default'] = default
        if kind != 'has':
            cur['type'] = TYPES[kind] if cur['type'] in ('flag', 'string') else cur['type']
    if 'target(c' in body or 'target(ctx' in body or '.region(' in body:
        args.setdefault('area', {'type': 'string', 'default': 'the selection', 'about': 'x1,y1,z1,x2,y2,z2'})
        brush = 'instead of area: one brush stroke centred here'
        for k in ('bx', 'by', 'bz'):
            args.setdefault(k, {'type': 'integer', 'about': brush})
        args.setdefault('radius', {'type': 'number', 'default': '3', 'about': 'brush radius (with bx,by,bz)'})
        args.setdefault('brush_shape', {'type': 'string', 'default': 'sphere', 'about': 'brush shape (with bx,by,bz)'})
    if depth >= 4:
        return
    for m in POS.finditer(body):
        for k in 'xyz':
            cur = args.setdefault(k, {'type': 'integer'})
            if m.group(1):
                cur['required'] = True
            elif 'default' not in cur:
                cur['default'] = 'player position'
    for m in CALL.finditer(body):
        owner, name = m.group(1), m.group(2)
        if name in SKIP or (owner, name) in seen:
            continue
        seen.add((owner, name))
        for b in methods(name, prefer, owner):
            scan(b, prefer, args, seen, depth + 1)


REG = re.compile(r'r\.(register|compute)\(\s*(?:cat|"(\w+)")\s*,\s*"(\w+)"\s*,\s*(?:\w+|\(\w+\))\s*->')
actions = {}
for f, text in sorted(files.items()):
    if os.sep + 'modules' + os.sep not in f:
        continue
    cat = re.search(r'String cat = "(\w+)"', text)
    for m in REG.finditer(text):
        body = lambda_body(text, m.end())
        args = {}
        scan(body, f, args, set(), 0)
        for internal in ('ghost', 'rseed'):
            args.pop(internal, None)
        for v in args.values():
            if v.get('default', '').startswith('l.get'):
                v['default'] = "current"
            if v.get('default', '').startswith('"') and v['default'].endswith('"'):
                v['default'] = v['default'][1:-1]
        actions[m.group(3)] = {'category': m.group(2) or (cat.group(1) if cat else os.path.basename(f)[:-11].lower()), 'args': dict(sorted(args.items()))}

os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, 'w', encoding='utf8', newline='\n') as o:
    json.dump(dict(sorted(actions.items())), o, ensure_ascii=False, indent=1)
print(len(actions), 'actions,', sum(len(a['args']) for a in actions.values()), 'arguments ->', OUT)
