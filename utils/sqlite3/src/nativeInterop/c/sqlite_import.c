#include "sqlite3.h"
#include <string.h>

void* mm_sqlite_snapshot(const void* bytes, long long size) {
    sqlite3* db = NULL;
    if (sqlite3_open(":memory:", &db) != SQLITE_OK) {
        sqlite3_close(db);
        return NULL;
    }
    unsigned char* copy = sqlite3_malloc64(size);
    if (!copy) {
        sqlite3_close(db);
        return NULL;
    }
    memcpy(copy, bytes, size);
    if (sqlite3_deserialize(db, "main", copy, size, size,
            SQLITE_DESERIALIZE_FREEONCLOSE | SQLITE_DESERIALIZE_READONLY) != SQLITE_OK ||
        sqlite3_exec(db, "PRAGMA trusted_schema=OFF; PRAGMA query_only=ON", NULL, NULL, NULL) != SQLITE_OK) {
        sqlite3_close(db);
        return NULL;
    }
    return db;
}

int mm_sqlite_ratio_function(void* db, void (*ratio)(sqlite3_context*, int, sqlite3_value**)) {
    return sqlite3_create_function_v2(db, "decimal_ratio", 2, SQLITE_UTF8 | SQLITE_DETERMINISTIC, NULL, ratio, NULL, NULL, NULL);
}

void mm_sqlite_result_text(sqlite3_context* context, const char* text) {
    sqlite3_result_text(context, text, -1, SQLITE_TRANSIENT);
}

const char* mm_sqlite_value_text(sqlite3_value* value) {
    return (const char*) sqlite3_value_text(value);
}

const char* mm_sqlite_column_text(sqlite3_stmt* stmt, int column) {
    return (const char*) sqlite3_column_text(stmt, column);
}

void* mm_sqlite_open_immutable(const char* uri) {
    sqlite3* db = NULL;
    if (sqlite3_open_v2(uri, &db, SQLITE_OPEN_READONLY | SQLITE_OPEN_URI, NULL) != SQLITE_OK) {
        sqlite3_close(db);
        return NULL;
    }
    return db;
}
