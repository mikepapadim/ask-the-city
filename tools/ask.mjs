// One question to the running demo, with everything that comes back. node tools/ask.mjs "Where do people go on Friday nights?"
const socket = new WebSocket('ws://localhost:8098/city'); socket.onopen = () => socket.send(process.argv[2] ?? '');
setTimeout(() => process.exit(1), 60000).unref();
socket.onmessage = e => { const m = JSON.parse(e.data); for (const k of ['values', 'counts', 'hours', 'flows']) if (m[k]) m[k] = `${m[k].length} numbers`; console.log(JSON.stringify(m)); if (m.kind === 'words' || m.kind === 'problem' || !process.argv[2]) process.exit(); };
