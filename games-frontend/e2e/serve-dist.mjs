// Small dependency-free static + proxy server for the Playwright suite.
// Serves games-frontend/dist on a fixed port and forwards /api/* to the
// backend so the app runs same-origin (API_BASE is '' -> relative URLs,
// no CORS involved). A dead backend produces 502 (never 404) so the app's
// resync error handling treats it as a transient failure, not a missing room.
// WebSocket upgrades on /ws are tunnelled to the backend STOMP endpoint.
import http from 'node:http';
import net from 'node:net';
import { promises as fs } from 'node:fs';
import path from 'node:path';

const PORT = Number(process.env.E2E_DIST_PORT || 4179);
const BACKEND = process.env.E2E_BACKEND_URL || 'http://127.0.0.1:8080';
const DIST = path.resolve(process.cwd(), 'dist');

const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.map': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
};

function proxyApi(req, res) {
  const target = new URL(req.url, BACKEND);
  const upstream = http.request(
    {
      hostname: target.hostname,
      port: target.port,
      path: target.pathname + target.search,
      method: req.method,
      headers: { ...req.headers, host: target.host },
    },
    (upRes) => {
      res.writeHead(upRes.statusCode || 502, upRes.headers);
      upRes.pipe(res);
    }
  );
  upstream.on('error', () => {
    if (!res.headersSent) {
      res.writeHead(502, { 'content-type': 'application/json' });
    }
    res.end(JSON.stringify({ error: 'Bad Gateway: backend unavailable', status: 502 }));
  });
  req.pipe(upstream);
}

async function serveStatic(req, res) {
  let urlPath;
  try {
    urlPath = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  } catch {
    res.writeHead(400);
    res.end('bad request');
    return;
  }
  if (urlPath === '/') urlPath = '/index.html';
  const file = path.normalize(path.join(DIST, urlPath));
  if (!file.startsWith(DIST)) {
    res.writeHead(403);
    res.end('forbidden');
    return;
  }
  try {
    const data = await fs.readFile(file);
    res.writeHead(200, { 'content-type': TYPES[path.extname(file)] || 'application/octet-stream' });
    res.end(data);
  } catch {
    res.writeHead(404, { 'content-type': 'text/plain' });
    res.end('not found');
  }
}

const server = http.createServer((req, res) => {
  if (req.url === '/__e2e-health') {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: true, backend: BACKEND, dist: DIST }));
    return;
  }
  if (req.url.startsWith('/api')) {
    proxyApi(req, res);
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405);
    res.end();
    return;
  }
  serveStatic(req, res);
});

function proxyWsUpgrade(req, socket, head) {
  if (!req.url || !req.url.startsWith('/ws')) {
    socket.destroy();
    return;
  }
  const target = new URL(BACKEND);
  const port = Number(target.port || (target.protocol === 'https:' ? 443 : 80));
  const upstream = net.connect(port, target.hostname, () => {
    const headers = { ...req.headers, host: target.host };
    const lines = [`${req.method} ${req.url} HTTP/${req.httpVersion}`];
    for (const [key, value] of Object.entries(headers)) {
      if (Array.isArray(value)) value.forEach((v) => lines.push(`${key}: ${v}`));
      else if (value !== undefined) lines.push(`${key}: ${value}`);
    }
    upstream.write(`${lines.join('\r\n')}\r\n\r\n`);
    if (head && head.length) upstream.write(head);
    upstream.pipe(socket);
    socket.pipe(upstream);
  });
  upstream.on('error', () => socket.destroy());
  socket.on('error', () => upstream.destroy());
  socket.on('close', () => upstream.destroy());
  upstream.on('close', () => socket.destroy());
}

server.on('upgrade', proxyWsUpgrade);

server.listen(PORT, '127.0.0.1', () => {
  console.log(`[serve-dist] http://127.0.0.1:${PORT} -> dist=${DIST} api=${BACKEND} ws=${BACKEND}/ws`);
});
