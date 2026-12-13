// CORS proxy for the Metrolist web build.
//
// YouTube rejects browser requests from foreign origins, so the web app sends its YouTube traffic here.
// Headers a page cannot set (User-Agent, Cookie, Origin, Referer) arrive as x-metrolist-<name> and are
// restored before the request goes upstream. Media URLs carry their headers in the `h` query parameter
// because an <audio> element cannot set request headers.
//
// The handler uses only the standard fetch API, so the same file runs on Cloudflare Workers
// (`npx wrangler deploy`) and Deno (`deno serve --port 8787 worker.js`).

const TARGET_HOSTS = [
  "youtube.com",
  "youtube-nocookie.com",
  "youtubei.googleapis.com",
  "googlevideo.com",
  "google.com",
  "ytimg.com",
  "ggpht.com",
  "googleusercontent.com",
];

const RESTORED_HEADERS = ["user-agent", "cookie", "origin", "referer"];

const STRIPPED_REQUEST_HEADERS = new Set([
  "host",
  "origin",
  "referer",
  "cookie",
  "connection",
  "content-length",
  "cf-connecting-ip",
  "cf-ipcountry",
  "cf-ray",
  "cf-visitor",
  "cf-worker",
  "true-client-ip",
  "x-forwarded-for",
  "x-forwarded-host",
  "x-forwarded-proto",
  "x-real-ip",
]);

const STRIPPED_RESPONSE_HEADERS = [
  "set-cookie",
  "content-security-policy",
  "content-security-policy-report-only",
  "cross-origin-resource-policy",
  "cross-origin-opener-policy",
  "x-frame-options",
  "strict-transport-security",
  "alt-svc",
  "report-to",
  "nel",
];

// googlevideo throttles or refuses open-ended range requests, so `bytes=N-` is served in bounded chunks.
// Media elements follow the returned Content-Range and request the next chunk themselves.
const MEDIA_CHUNK_BYTES = 4 * 1024 * 1024;

function hostAllowed(hostname) {
  return TARGET_HOSTS.some((host) => hostname === host || hostname.endsWith("." + host));
}

function allowedOrigins(env) {
  return String((env && env.ALLOWED_ORIGINS) || "")
    .split(",")
    .map((origin) => origin.trim().replace(/\/+$/, ""))
    .filter(Boolean);
}

function isLocalOrigin(origin) {
  try {
    const { protocol, hostname } = new URL(origin);
    return protocol === "http:" && (hostname === "localhost" || hostname === "127.0.0.1" || hostname === "[::1]");
  } catch {
    return false;
  }
}

// Media elements send no Origin header for plain <audio src> loads, so the Referer's origin is checked instead.
function callerOrigin(request) {
  const origin = request.headers.get("origin");
  if (origin) return origin;
  const referer = request.headers.get("referer");
  if (!referer) return null;
  try {
    return new URL(referer).origin;
  } catch {
    return null;
  }
}

function originAllowed(origin, env) {
  if (!origin) return false;
  const allowed = allowedOrigins(env);
  return allowed.includes("*") || allowed.includes(origin) || isLocalOrigin(origin);
}

function corsHeaders(request, origin) {
  const headers = new Headers();
  headers.set("access-control-allow-origin", origin || "*");
  headers.set("access-control-allow-methods", "GET, HEAD, POST, OPTIONS");
  headers.set("access-control-allow-headers", request.headers.get("access-control-request-headers") || "*");
  headers.set("access-control-expose-headers", "*");
  headers.set("access-control-max-age", "86400");
  headers.set("vary", "origin");
  return headers;
}

function decodeHeaderParam(value) {
  if (!value) return {};
  try {
    const base64 = value.replace(/-/g, "+").replace(/_/g, "/");
    const binary = atob(base64 + "=".repeat((4 - (base64.length % 4)) % 4));
    const json = new TextDecoder().decode(Uint8Array.from(binary, (char) => char.charCodeAt(0)));
    const parsed = JSON.parse(json);
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

function upstreamHeaders(request, mediaHeaders, target) {
  const headers = new Headers();
  for (const [name, value] of request.headers) {
    const lower = name.toLowerCase();
    if (STRIPPED_REQUEST_HEADERS.has(lower) || lower.startsWith("sec-") || lower.startsWith("x-metrolist-")) continue;
    headers.set(name, value);
  }
  for (const name of RESTORED_HEADERS) {
    const value = request.headers.get("x-metrolist-" + name);
    if (value) headers.set(name, value);
  }
  for (const [name, value] of Object.entries(mediaHeaders)) {
    const lower = name.toLowerCase();
    if (typeof value !== "string") continue;
    if (RESTORED_HEADERS.includes(lower) || !STRIPPED_REQUEST_HEADERS.has(lower)) headers.set(name, value);
  }
  const range = headers.get("range");
  const open = range && /^bytes=(\d+)-$/.exec(range.trim());
  if (open && target.hostname.endsWith("googlevideo.com")) {
    const start = Number(open[1]);
    headers.set("range", `bytes=${start}-${start + MEDIA_CHUNK_BYTES - 1}`);
  }
  return headers;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const origin = callerOrigin(request);

    if (!originAllowed(origin, env)) {
      return new Response("Origin not allowed", { status: 403 });
    }
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders(request, request.headers.get("origin")) });
    }
    if (!["GET", "HEAD", "POST"].includes(request.method)) {
      return new Response("Method not allowed", { status: 405, headers: corsHeaders(request, request.headers.get("origin")) });
    }

    let target;
    try {
      target = new URL(url.searchParams.get("url") || "");
    } catch {
      return new Response("Missing or invalid url parameter", { status: 400, headers: corsHeaders(request, request.headers.get("origin")) });
    }
    if (target.protocol !== "https:" || !hostAllowed(target.hostname)) {
      return new Response("Target host not allowed", { status: 403, headers: corsHeaders(request, request.headers.get("origin")) });
    }

    const upstream = await fetch(target.toString(), {
      method: request.method,
      headers: upstreamHeaders(request, decodeHeaderParam(url.searchParams.get("h")), target),
      body: request.method === "POST" ? await request.arrayBuffer() : undefined,
      redirect: "follow",
    });

    const headers = new Headers(upstream.headers);
    for (const name of STRIPPED_RESPONSE_HEADERS) headers.delete(name);
    for (const [name, value] of corsHeaders(request, request.headers.get("origin"))) headers.set(name, value);
    return new Response(upstream.body, { status: upstream.status, statusText: upstream.statusText, headers });
  },
};
