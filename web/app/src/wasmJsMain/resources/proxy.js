// Routes YouTube traffic through the Metrolist CORS proxy (see web/proxy/worker.js).
(function () {
  const STORAGE_KEY = "metrolist.proxy";
  const PROXIED_HOSTS = ["youtube.com", "youtube-nocookie.com", "youtubei.googleapis.com", "googlevideo.com", "google.com"];
  // A page cannot send these; the proxy restores them from x-metrolist-<name>.
  const RESTORED_HEADERS = new Set(["user-agent", "cookie", "origin", "referer"]);
  const BROWSER_MANAGED_HEADERS = new Set(["host", "connection", "content-length", "accept-encoding", "keep-alive", "te", "trailer", "upgrade"]);

  function normalize(value) {
    return String(value || "").trim().replace(/\/+$/, "");
  }

  const params = new URLSearchParams(location.search);
  if (params.has("proxy")) {
    const value = normalize(params.get("proxy"));
    if (value) localStorage.setItem(STORAGE_KEY, value);
    else localStorage.removeItem(STORAGE_KEY);
    params.delete("proxy");
    const query = params.toString();
    history.replaceState(null, "", location.pathname + (query ? "?" + query : "") + location.hash);
  }

  const base = normalize(localStorage.getItem(STORAGE_KEY) || window.METROLIST_DEFAULT_PROXY);
  window.metrolistProxyBase = base;
  window.metrolistSetProxy = function (value) {
    const normalized = normalize(value);
    if (normalized) localStorage.setItem(STORAGE_KEY, normalized);
    else localStorage.removeItem(STORAGE_KEY);
  };

  function proxied(hostname) {
    return PROXIED_HOSTS.some((host) => hostname === host || hostname.endsWith("." + host));
  }

  function proxyUrl(target, headerParam) {
    return base + "/?url=" + encodeURIComponent(target) + (headerParam ? "&h=" + headerParam : "");
  }

  function forEachHeader(source, callback) {
    if (!source) return;
    if (source instanceof Headers) source.forEach((value, name) => callback(name, value));
    else if (Array.isArray(source)) source.forEach((pair) => callback(pair[0], pair[1]));
    else Object.keys(source).forEach((name) => callback(name, source[name]));
  }

  function base64Url(text) {
    const bytes = new TextEncoder().encode(text);
    let binary = "";
    for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
    return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }

  window.metrolistProxyMediaUrl = function (url, headersJson) {
    if (!base) return url;
    let target;
    try {
      target = new URL(url);
    } catch (e) {
      return url;
    }
    if (!proxied(target.hostname)) return url;
    const headers = headersJson && headersJson !== "{}" ? base64Url(headersJson) : "";
    return proxyUrl(target.href, headers);
  };

  if (!base) return;
  const nativeFetch = window.fetch.bind(window);
  window.fetch = function (input, init) {
    const original = input instanceof Request ? input.url : String(input);
    let target;
    try {
      target = new URL(original, location.href);
    } catch (e) {
      return nativeFetch(input, init);
    }
    if (!proxied(target.hostname)) return nativeFetch(input, init);

    // Read headers from the caller's object: once copied into a Request the browser silently drops forbidden ones.
    const headers = new Headers();
    const source = init && init.headers !== undefined ? init.headers : input instanceof Request ? input.headers : undefined;
    forEachHeader(source, function (name, value) {
      const lower = String(name).toLowerCase();
      if (BROWSER_MANAGED_HEADERS.has(lower)) return;
      if (RESTORED_HEADERS.has(lower)) headers.set("x-metrolist-" + lower, value);
      else if (!lower.startsWith("sec-") && !lower.startsWith("proxy-")) headers.set(name, value);
    });
    const options = Object.assign({}, init, { headers: headers, credentials: "omit", mode: "cors", referrerPolicy: "strict-origin" });
    if (input instanceof Request) return nativeFetch(new Request(proxyUrl(target.href), input), options);
    return nativeFetch(proxyUrl(target.href), options);
  };
})();
