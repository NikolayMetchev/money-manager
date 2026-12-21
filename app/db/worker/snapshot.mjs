import sqlite3InitModule from "@sqlite.org/sqlite-wasm";
import { deserialize } from "./handler.mjs";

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
