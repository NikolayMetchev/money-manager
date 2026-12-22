import sqlite3InitModule from "@sqlite.org/sqlite-wasm";


// A new in-memory database holding `bytes` (a whole database file).
export function deserialize(sqlite3, bytes) {
  const { capi, wasm } = sqlite3;
  const db = new sqlite3.oo1.DB(":memory:");
  try {
    const pointer = wasm.allocFromTypedArray(bytes);
    const flags = capi.SQLITE_DESERIALIZE_FREEONCLOSE | capi.SQLITE_DESERIALIZE_RESIZEABLE;
    db.checkRc(capi.sqlite3_deserialize(db.pointer, "main", pointer, bytes.byteLength, bytes.byteLength, flags));
    return db;
  } catch (e) {
    db.close();
    throw e;
  }
}

let module;

export async function openSnapshot(bytes, ratio) {
  const sqlite3 = await (module ??= sqlite3InitModule());
  const db = deserialize(sqlite3, bytes);
  try {
    db.exec("PRAGMA trusted_schema=OFF; PRAGMA query_only=ON");
    db.createFunction({name: "decimal_ratio", arity: 2, xFunc: (_ctx, numerator, denominator) =>
      ratio(numerator == null ? null : String(numerator), denominator == null ? null : String(denominator))});
    return {
      query(sql) {
        const stmt = db.prepare(sql);
        try {
          if (!stmt.isReadOnly()) throw new Error("A query is one SELECT");
          const columns = stmt.getColumnNames();
          const rows = [];
          while (stmt.step()) {
            rows.push(columns.map((_, index) => sqlite3.capi.sqlite3_column_text(stmt.pointer, index)));
          }
          return {columns, rows};
        } finally {
          stmt.finalize();
        }
      },
      close() { db.close(); }
    };
  } catch (error) {
    db.close();
    throw error;
  }
}
