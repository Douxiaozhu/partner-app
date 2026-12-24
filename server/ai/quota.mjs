// One private SQLite-backed Durable Object for all edges. No journal/D1 binding.
// The regular Worker reserves its budget before inference. The free QA Worker
// uses the same object class for atomic device registration, never for billing.
export class AIQuota {
  constructor(state) {
    this.storage = state.storage;
    this.sql = state.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS pilot_devices (invitation TEXT PRIMARY KEY, subject TEXT NOT NULL)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS usage (
      subject TEXT PRIMARY KEY, day INTEGER, minute INTEGER,
      burst INTEGER, calls INTEGER, cost INTEGER
    )`);
  }

  async fetch(request) {
    const { subject, charge, ceiling, pilot, install } = await request.json();
    const result = this.reserve(subject, charge, ceiling, Date.now(), pilot, install);
    if (result === 200 && !pilot && await this.storage.getAlarm() === null) {
      await this.storage.setAlarm((Math.floor(Date.now() / 86400000) + 1) * 86400000);
    }
    return new Response(null, { status: result });
  }

  async alarm() {
    this.sql.exec("DELETE FROM usage WHERE day < ?", Math.floor(Date.now() / 86400000));
    if (this.sql.exec("SELECT 1 FROM usage LIMIT 1").toArray().length) {
      await this.storage.setAlarm((Math.floor(Date.now() / 86400000) + 1) * 86400000);
    }
  }

  authorizePilot(subject, install) {
    if (typeof subject !== "string") return 403;
    // Legacy manual grants have already been matched against the reviewed list.
    if (install === undefined) return /^[0-9a-f]{32}$/.test(subject) ? 200 : 403;
    if (!install || typeof install.invitation !== "string" || !/^[0-9a-f]{64}$/.test(install.invitation) ||
        !/^[0-9a-f]{64}$/.test(subject)) return 403;
    return this.storage.transactionSync(() => {
      const [bound] = this.sql.exec("SELECT subject FROM pilot_devices WHERE invitation=?",install.invitation).toArray();
      if (bound) return bound.subject === subject ? 200 : 403;
      if (install.open !== true) return 403;
      if (install.presented !== true) return 428;
      this.sql.exec("INSERT INTO pilot_devices(invitation,subject) VALUES (?,?)",install.invitation,subject);
      return 200;
    });
  }

  reserve(subject, charge, ceiling, now, pilot = false, install = undefined) {
    // Only the internal free Worker sets this flag. Neither the old pilot
    // counters nor the regular Worker's user/global counts constrain Gemini.
    if (pilot === true) {
      if (charge !== 0 || ceiling !== 0) return 403;
      return this.authorizePilot(subject, install);
    }
    if (pilot !== false || install !== undefined) return 403;
    const day = Math.floor(now / 86400000);
    const minute = Math.floor(now / 60000);
    return this.storage.transactionSync(() => {
      const read = key => {
        const [row] = this.sql.exec("SELECT * FROM usage WHERE subject=? AND day=?", key, day).toArray();
        return { burst: row?.minute === minute ? row.burst : 0, calls: row?.calls ?? 0, cost: row?.cost ?? 0 };
      };
      const user = read(subject);
      const all = read("global");
      if (user.burst >= 4 || user.calls >= 20 || all.calls >= 500) return 429;
      if (charge > 0 && all.cost + charge > ceiling) return 403;
      for (const [key, row] of [[subject, user], ["global", all]]) {
        this.sql.exec("INSERT OR REPLACE INTO usage VALUES (?,?,?,?,?,?)",
          key, day, minute, row.burst + 1, row.calls + 1, row.cost + charge);
      }
      return 200;
    });
  }
}
