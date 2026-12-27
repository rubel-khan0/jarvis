package com.jarvis.assistant.tools

import android.util.Base64
import com.google.gson.JsonObject

/** Real file operations on projects, run by a small Python script inside Termux. */
class Workspace(private val termux: TermuxBridge) {

    fun run(action: String, path: String, text: String = "", replacement: String = ""): JsonObject {
        val command = "python3 - ${quote(action)} ${quote(path)} ${encode(text)} ${encode(replacement)} " +
            "<<'JARVIS_PY'\n$SCRIPT\nJARVIS_PY"
        return termux.run(command)
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private fun encode(value: String) =
        quote(Base64.encodeToString(value.toByteArray(), Base64.NO_WRAP))

    private companion object {
        val SCRIPT = """
import base64, os, shutil, sys, time
action, path = sys.argv[1], sys.argv[2]
text, new = (base64.b64decode(a).decode() for a in sys.argv[3:5])
home = os.path.realpath(os.path.expanduser('~'))
p = os.path.realpath(os.path.expanduser(path or '~'))
store = os.path.join(home, 'jarvis-backups')
skip = {'.git', 'build', '.gradle', 'node_modules'}
if p != home and not p.startswith(home + '/'):
    sys.exit('Only paths inside the Termux home are allowed')

def files():
    for root, dirs, names in os.walk(p):
        dirs[:] = sorted(d for d in dirs if d not in skip)
        for n in sorted(names):
            yield os.path.join(root, n)

def backup():
    if os.path.isfile(p):
        d = os.path.join(store, str(time.time_ns()), os.path.relpath(p, home))
        os.makedirs(os.path.dirname(d), exist_ok=True)
        shutil.copy2(p, d)

def save(data):
    backup()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    open(p, 'w').write(data)
    print('Saved', p)

if action == 'projects':
    base = os.path.join(home, 'jarvis-projects')
    found = [os.path.join(b, d) for b in (base, home) if os.path.isdir(b) for d in os.listdir(b)]
    print('\n'.join(sorted(x for x in found if os.path.isdir(os.path.join(x, '.git')) or x.startswith(base + '/'))))
elif action == 'list':
    print('\n'.join([os.path.relpath(f, p) for f in files()][:600]))
elif action == 'search':
    hits = 0
    for f in files():
        if os.path.getsize(f) > 300000: continue
        for i, line in enumerate(open(f, errors='ignore'), 1):
            if text in line and hits < 100:
                print(f'{f}:{i}: {line.strip()[:200]}'); hits += 1
elif action == 'read':
    if os.path.getsize(p) > 45000: sys.exit('File is too large to open here; use search')
    sys.stdout.write(open(p).read())
elif action == 'write':
    save(text)
elif action == 'replace':
    data = open(p).read()
    if not text or data.count(text) != 1: sys.exit(f'old text must match exactly once, found {data.count(text) if text else 0}')
    save(data.replace(text, new))
elif action == 'rollback':
    rel = os.path.relpath(p, home)
    for stamp in sorted(os.listdir(store) if os.path.isdir(store) else [], reverse=True):
        old = os.path.join(store, stamp, rel)
        if os.path.isfile(old):
            shutil.copy2(old, p); os.remove(old); print('Restored', p); break
    else: sys.exit('No backup for this file')
elif action == 'log':
    import subprocess
    run = lambda *a: subprocess.run(a, cwd=p, capture_output=True, text=True).stdout.strip()
    last = run('gh', 'run', 'list', '-L', '1', '--json', 'databaseId,status,conclusion', '-q', '.[0] | "\\(.databaseId) \\(.status) \\(.conclusion)"')
    if not last: sys.exit('No GitHub Actions run found')
    print(last)
    if last.endswith('failure'): print(run('gh', 'run', 'view', last.split()[0], '--log-failed')[-20000:])
else: sys.exit('Unknown action')
""".trim()
    }
}
