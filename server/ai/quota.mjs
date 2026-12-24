// One private SQLite-backed Durable Object for all edges. No journal/D1 binding.
// Reserve charge BEFORE inference. A failed or timed-out provider may still bill.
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
    if (result === 200 && await this.storage.getAlarm() === null) {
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

  reserve(subject, charge, ceiling, now, pilot = false, install = undefined) {
    const day = Math.floor(now / 86400000);
    const minute = Math.floor(now / 60000);
    return this.storage.transactionSync(() => {
      // Serialize first use and quota reservation in the same transaction.
      // A rejected request, including a 428 challenge, spends no allowance.
      let claim = false;
      if (install !== undefined) {
        if (!pilot || !install || !/^[0-9a-f]{64}$/.test(install.invitation) ||
            !/^[0-9a-f]{64}$/.test(subject)) return 403;
        const [bound] = this.sql.exec("SELECT subject FROM pilot_devices WHERE invitation=?",install.invitation).toArray();
        if (bound && bound.subject !== subject) return 403;
        if (!bound) {
          if (install.open !== true) return 403;
          if (install.presented !== true) return 428;
          claim = true;
        }
      }
      const read = key => {
        const [row] = this.sql.exec("SELECT * FROM usage WHERE subject=? AND day=?", key, day).toArray();
        return { burst: row?.minute === minute ? row.burst : 0, calls: row?.calls ?? 0, cost: row?.cost ?? 0 };
      };
      const user = read(subject);
      const all = read("global");
      // Shared across all approved devices and PoPs, including upstream failures.
      if (pilot && (all.burst >= 2 || all.calls >= 10 || charge !== 0 || ceiling !== 0)) return 429;
      if (user.burst >= 4 || user.calls >= 20 || all.calls >= 500) return 429;
      if (charge > 0 && all.cost + charge > ceiling) return 403;
      if (claim) this.sql.exec("INSERT INTO pilot_devices(invitation,subject) VALUES (?,?)",install.invitation,subject);
      for (const [key, row] of [[subject, user], ["global", all]]) {
        this.sql.exec("INSERT OR REPLACE INTO usage VALUES (?,?,?,?,?,?)",
          key, day, minute, row.burst + 1, row.calls + 1, row.cost + charge);
      }
      return 200;
    });
  }
}
