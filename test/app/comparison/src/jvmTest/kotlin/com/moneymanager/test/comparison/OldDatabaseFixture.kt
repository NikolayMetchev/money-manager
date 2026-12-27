package com.moneymanager.test.comparison

import java.nio.file.Path
import java.sql.DriverManager

/**
 * A database as the old app left one, with as much of its schema as is read. In it: a PayPal statement that was imported, an
 * earlier choice for the same file, an ignored file, a download, and movements one of which is excluded and one of which
 * belongs to an account that only mirrors another record.
 */
fun writeOldDatabase(
    file: Path,
    statementChecksum: String,
) {
    DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
        connection.createStatement().use { statement ->
            (SCHEMA + rows(statementChecksum)).split(';').filter { it.isNotBlank() }.forEach { statement.execute(it) }
        }
    }
}

const val ANSWER = """{"transaction_details": []}"""
const val ANSWER_URL = "https://api-m.paypal.com/v1/reporting/transactions"

private const val SCHEMA = """
    CREATE TABLE account (id INTEGER PRIMARY KEY, name TEXT);
    CREATE TABLE account_attribute (account_id INTEGER, attribute_type_id INTEGER, attribute_value TEXT);
    CREATE TABLE account_mapping (id INTEGER PRIMARY KEY, strategy_id TEXT, value_pattern TEXT, account_id INTEGER);
    CREATE TABLE currency (id INTEGER PRIMARY KEY, code TEXT, name TEXT, scale_factor INTEGER);
    CREATE TABLE crypto (id INTEGER PRIMARY KEY, code TEXT, name TEXT, scale_factor INTEGER);
    CREATE TABLE asset_alias (alias TEXT, asset_id INTEGER);
    CREATE TABLE csv_import_metadata (id TEXT, original_file_name TEXT, import_timestamp INTEGER, file_checksum TEXT,
        file_last_modified INTEGER, ignored INTEGER);
    CREATE TABLE csv_import_application (id TEXT, csv_import_id TEXT, strategy_name TEXT, applied_at INTEGER, account_id INTEGER);
    CREATE TABLE pdf_import_typed (csv_import_id TEXT);
    CREATE TABLE pdf_import_line (csv_import_id TEXT, page INTEGER, line INTEGER, text TEXT);
    CREATE TABLE pdf_import_blob (csv_import_id TEXT, file_bytes BLOB);
    CREATE TABLE api_import_strategy (id TEXT, name TEXT);
    CREATE TABLE api_credential (id INTEGER PRIMARY KEY, strategy_id TEXT);
    CREATE TABLE api_session (id INTEGER PRIMARY KEY, created_at INTEGER, credential_id INTEGER);
    CREATE TABLE api_request (id INTEGER PRIMARY KEY, url TEXT);
    CREATE TABLE api_response (id INTEGER PRIMARY KEY, request_id INTEGER, session_id INTEGER, json TEXT);
    CREATE TABLE transfer (id INTEGER PRIMARY KEY, source_account_id INTEGER, target_account_id INTEGER, asset_id INTEGER,
        amount TEXT);
    CREATE TABLE trade (id INTEGER PRIMARY KEY, from_account_id INTEGER, from_asset_id INTEGER, from_amount TEXT,
        to_account_id INTEGER, to_asset_id INTEGER, to_amount TEXT);
    CREATE TABLE transfer_attribute (transaction_id INTEGER, attribute_type_id INTEGER);
    CREATE TABLE trade_attribute (trade_id INTEGER, attribute_type_id INTEGER);
"""

private fun rows(statementChecksum: String) =
    """
    INSERT INTO account VALUES (1, 'PayPal'), (2, 'Bank'), (3, 'Mirror');
    INSERT INTO account_attribute VALUES (2, -8, '1234'), (3, -9, 'PayPal');
    INSERT INTO account_mapping VALUES (1, NULL, 'MY BANK', 2), (2, 'one strategy', 'ELSEWHERE', 2);
    INSERT INTO currency VALUES (1, 'GBP', 'British Pound', 100);
    INSERT INTO crypto VALUES (2, 'BTC', 'Bitcoin', 100000000);
    INSERT INTO asset_alias VALUES ('XBT', 2);
    INSERT INTO csv_import_metadata VALUES ('a', 'paypal.csv', 1, '$statementChecksum', 1700000000000, 0),
        ('b', 'ignored.csv', 2, 'another', 1700000000000, 1);
    INSERT INTO csv_import_application VALUES ('1', 'a', 'Bank CSV', 1, 2), ('2', 'a', 'PayPal CSV', 2, 1),
        ('3', 'b', 'PayPal CSV', 3, 1);
    INSERT INTO api_import_strategy VALUES ('s', 'PayPal API');
    INSERT INTO api_credential VALUES (1, 's');
    INSERT INTO api_session VALUES (1, 1700000000000, 1);
    INSERT INTO api_request VALUES (1, '$ANSWER_URL');
    INSERT INTO api_response VALUES (1, 1, 1, '$ANSWER');
    INSERT INTO transfer VALUES (1, 2, 1, 1, '1000'), (2, 2, 1, 1, '999'), (3, 2, 3, 1, '500');
    INSERT INTO trade VALUES (4, 1, 1, '250', 1, 2, '150000000');
    INSERT INTO transfer_attribute VALUES (2, -1);
"""
