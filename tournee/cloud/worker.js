// The private space the Tournée app fetches tours from (Cloudflare Worker + D1 database "tournee").
//
//   GET /tours       the newest tours: { tours: [{ id, title, dates, first, last, stops, version }] }
//   GET /tours/<id>  one tour file (format 1), its version in the X-Tour-Version header
//
// Read-only: tours are written straight to the database (see publish.py). Every request needs
// "Authorization: Bearer <code>"; the server only knows the code's SHA-256 (secret CODE_SHA256).

const reply = (status, body, headers = {}) =>
  new Response(typeof body === "string" ? body : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...headers },
  });

async function allowed(request, env) {
  const given = (request.headers.get("Authorization") || "").match(/^Bearer (.{1,200})$/)?.[1];
  if (!given || !/^[0-9a-f]{64}$/.test(env.CODE_SHA256 || "")) return false;
  // Spaces, dashes and lower case don't matter.
  const code = given.replace(/[^0-9a-z]/gi, "").toUpperCase();
  const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(code)));
  const want = Uint8Array.from(env.CODE_SHA256.match(/../g), (h) => parseInt(h, 16));
  return crypto.subtle.timingSafeEqual(hash, want);
}

function summary({ id, version, body }) {
  try {
    const t = JSON.parse(body);
    const days = t.stops.map((s) => s.day).sort();
    return {
      id, version, title: t.title || `Tournée ${id}`, dates: t.dates || "",
      first: days[0] || "", last: days[days.length - 1] || "", stops: t.stops.length,
    };
  } catch {
    return null; // one broken file must not hide the others
  }
}

export default {
  async fetch(request, env) {
    if (request.method !== "GET") return reply(405, { error: "method" });
    if (!(await allowed(request, env))) return reply(401, { error: "code" });
    const path = new URL(request.url).pathname;
    if (path === "/tours") {
      const { results } = await env.DB.prepare("SELECT id, version, body FROM tours ORDER BY version DESC LIMIT 30").all();
      return reply(200, { tours: results.map(summary).filter(Boolean) });
    }
    const id = path.match(/^\/tours\/([0-9A-Za-z_-]{1,40})$/)?.[1];
    const row = id && (await env.DB.prepare("SELECT version, body FROM tours WHERE id = ?").bind(id).first());
    return row ? reply(200, row.body, { "X-Tour-Version": String(row.version) }) : reply(404, { error: "tour" });
  },
};
