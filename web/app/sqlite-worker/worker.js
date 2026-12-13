// Web worker behind androidx.sqlite's WebWorkerSQLiteDriver.
// Protocol: {id, data: {cmd: "open" | "prepare" | "step" | "close", ...}} -> {id, data, error}.
// Databases persist in OPFS through the SAH pool VFS, which needs no cross-origin isolation headers.
import sqlite3InitModule from '@sqlite.org/sqlite-wasm';

const SQLITE_NULL = 5;

const databases = new Map();
const statements = new Map();
let nextDatabaseId = 1;
let nextStatementId = 1;

const ready = (async () => {
  const sqlite3 = await sqlite3InitModule();
  let pool = null;
  try {
    pool = await sqlite3.installOpfsSAHPoolVfs({ name: 'metrolist' });
  } catch (error) {
    // Another tab holds the pool, or the browser lacks OPFS: keep the session working in memory.
    console.warn('Metrolist: persistent storage unavailable, library changes last until the tab closes.', error);
  }
  return { sqlite3, pool };
})();

function openDatabase({ sqlite3, pool }, fileName) {
  if (pool && fileName !== ':memory:') {
    return new pool.OpfsSAHPoolDb('/' + fileName.replace(/^\/+/, ''));
  }
  return new sqlite3.oo1.DB(':memory:', 'c');
}

function toTransferable(value) {
  if (typeof value === 'bigint') return Number(value);
  return value === undefined ? null : value;
}

function step(sqlite3, entry, bindings) {
  const { stmt } = entry;
  stmt.reset(true);
  // The driver sends bindings as a 0-based array; SQLite parameters are 1-based.
  for (let index = 0; index < stmt.parameterCount; index++) {
    const value = bindings[index];
    stmt.bind(index + 1, value === undefined ? null : value);
  }
  const columnCount = stmt.columnCount;
  const rows = [];
  let columnTypes = null;
  try {
    while (stmt.step()) {
      if (columnTypes === null) {
        columnTypes = [];
        for (let column = 0; column < columnCount; column++) {
          columnTypes.push(sqlite3.capi.sqlite3_column_type(stmt.pointer, column));
        }
      }
      const row = [];
      for (let column = 0; column < columnCount; column++) {
        row.push(toTransferable(stmt.get(column)));
      }
      rows.push(row);
    }
  } finally {
    stmt.reset();
  }
  return { rows, columnTypes: columnTypes ?? new Array(columnCount).fill(SQLITE_NULL) };
}

async function handle(request) {
  const runtime = await ready;
  switch (request.cmd) {
    case 'open': {
      const databaseId = nextDatabaseId++;
      databases.set(databaseId, openDatabase(runtime, request.fileName));
      return { databaseId };
    }
    case 'prepare': {
      const db = databases.get(request.databaseId);
      if (!db) throw new Error('Unknown database ' + request.databaseId);
      let stmt;
      try {
        stmt = db.prepare(request.sql);
      } catch (error) {
        throw new Error(String((error && error.message) || error) + ' [' + request.sql + ']');
      }
      const statementId = nextStatementId++;
      statements.set(statementId, { stmt, databaseId: request.databaseId, sql: request.sql });
      // Stmt.getColumnNames() throws for statements without result columns (INSERT, UPDATE, ...).
      const columnNames = [];
      for (let column = 0; column < stmt.columnCount; column++) columnNames.push(stmt.getColumnName(column));
      return { statementId, parameterCount: stmt.parameterCount, columnNames };
    }
    case 'step': {
      const entry = statements.get(request.statementId);
      if (!entry) throw new Error('Unknown statement ' + request.statementId);
      try {
        return step(runtime.sqlite3, entry, request.bindings);
      } catch (error) {
        throw new Error(String((error && error.message) || error) + ' [' + entry.sql + ']');
      }
    }
    case 'close': {
      if (request.statementId != null) {
        statements.get(request.statementId)?.stmt.finalize();
        statements.delete(request.statementId);
      }
      if (request.databaseId != null) {
        for (const [statementId, entry] of statements) {
          if (entry.databaseId === request.databaseId) {
            entry.stmt.finalize();
            statements.delete(statementId);
          }
        }
        databases.get(request.databaseId)?.close();
        databases.delete(request.databaseId);
      }
      return null;
    }
    default:
      throw new Error('Unknown command ' + request.cmd);
  }
}

self.onmessage = async (event) => {
  const { id, data } = event.data;
  try {
    const result = await handle(data);
    self.postMessage({ id, data: result, error: null });
  } catch (error) {
    self.postMessage({ id, data: null, error: String((error && error.message) || error) });
  }
};
