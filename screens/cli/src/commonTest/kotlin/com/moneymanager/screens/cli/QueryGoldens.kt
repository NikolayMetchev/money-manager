package com.moneymanager.screens.cli

// Golden stdout of the commands over [seedQueryFixture]. A change to one is a change to the documented JSON
// (docs/cli-json.md): bump the schema version if it renames or removes a field.

internal const val ACCOUNTS_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": [
            {
                "id": 1,
                "name": "Corner Shop",
                "comparison": null,
                "own": false,
                "owners": [],
                "otherNames": [],
                "identifiers": [],
                "balances": [
                    {
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "25.5"
                    }
                ],
                "onlyUncounted": false,
                "feeAccount": null,
                "location": null
            },
            {
                "id": 2,
                "name": "Current",
                "comparison": null,
                "own": true,
                "owners": [
                    {
                        "id": 8,
                        "name": "Alice Smith"
                    }
                ],
                "otherNames": [],
                "identifiers": [],
                "balances": [
                    {
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "874.5"
                    }
                ],
                "onlyUncounted": false,
                "feeAccount": null,
                "location": null
            },
            {
                "id": 3,
                "name": "Current Saver",
                "comparison": null,
                "own": true,
                "owners": [
                    {
                        "id": 8,
                        "name": "Alice Smith"
                    }
                ],
                "otherNames": [],
                "identifiers": [],
                "balances": [
                    {
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "0"
                    }
                ],
                "onlyUncounted": false,
                "feeAccount": null,
                "location": null
            },
            {
                "id": 4,
                "name": "Employer",
                "comparison": null,
                "own": false,
                "owners": [],
                "otherNames": [],
                "identifiers": [],
                "balances": [
                    {
                        "assetId": 7,
                        "asset": "BTC",
                        "amount": "-0.00012345"
                    },
                    {
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "-1000"
                    }
                ],
                "onlyUncounted": false,
                "feeAccount": null,
                "location": null
            },
            {
                "id": 5,
                "name": "Wallet",
                "comparison": null,
                "own": true,
                "owners": [
                    {
                        "id": 8,
                        "name": "Alice Smith"
                    },
                    {
                        "id": 9,
                        "name": "Bob"
                    }
                ],
                "otherNames": [],
                "identifiers": [],
                "balances": [
                    {
                        "assetId": 7,
                        "asset": "BTC",
                        "amount": "0.00012345"
                    },
                    {
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "100"
                    }
                ],
                "onlyUncounted": false,
                "feeAccount": null,
                "location": null
            }
        ]
    }
    """.trimIndent()

internal const val BALANCES_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": [
            {
                "accountId": 5,
                "account": "Wallet",
                "comparison": null,
                "assetId": 7,
                "asset": "BTC",
                "amount": "0.00012345"
            },
            {
                "accountId": 5,
                "account": "Wallet",
                "comparison": null,
                "assetId": 6,
                "asset": "GBP",
                "amount": "100"
            }
        ]
    }
    """.trimIndent()

internal const val PEOPLE_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": [
            {
                "id": 8,
                "name": "Alice Smith",
                "favourite": false,
                "accounts": [
                    {
                        "id": 2,
                        "name": "Current"
                    },
                    {
                        "id": 3,
                        "name": "Current Saver"
                    },
                    {
                        "id": 5,
                        "name": "Wallet"
                    }
                ]
            },
            {
                "id": 9,
                "name": "Bob",
                "favourite": false,
                "accounts": [
                    {
                        "id": 5,
                        "name": "Wallet"
                    }
                ]
            },
            {
                "id": 10,
                "name": "Sam Lee",
                "favourite": false,
                "accounts": []
            },
            {
                "id": 11,
                "name": "Sam Lee",
                "favourite": false,
                "accounts": []
            }
        ]
    }
    """.trimIndent()

internal const val TRANSACTIONS_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": [
            {
                "id": 5,
                "date": "2024-03-04",
                "description": "Unsave",
                "voidReason": null,
                "legs": [
                    {
                        "id": 10,
                        "accountId": 2,
                        "account": "Current",
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "10",
                        "balanceAfter": "874.5"
                    },
                    {
                        "id": 9,
                        "accountId": 3,
                        "account": "Current Saver",
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "-10",
                        "balanceAfter": null
                    }
                ]
            },
            {
                "id": 4,
                "date": "2024-03-03",
                "description": "Save",
                "voidReason": null,
                "legs": [
                    {
                        "id": 7,
                        "accountId": 2,
                        "account": "Current",
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "-10",
                        "balanceAfter": "864.5"
                    },
                    {
                        "id": 8,
                        "accountId": 3,
                        "account": "Current Saver",
                        "assetId": 6,
                        "asset": "GBP",
                        "amount": "10",
                        "balanceAfter": null
                    }
                ]
            }
        ],
        "nextCursor": "2024-03-03.1709424000000.4"
    }
    """.trimIndent()

internal const val IMPORT_DIRS_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": [
            {
                "id": 1,
                "name": "Statements",
                "localPath": null,
                "device": null,
                "driveId": "drive-folder-id",
                "addsWithoutAsking": false,
                "files": 0,
                "added": 0,
                "accounts": []
            }
        ]
    }
    """.trimIndent()

internal const val TRANSACTION_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": {
            "id": 3,
            "date": "2024-03-02",
            "description": "Milk",
            "voidReason": null,
            "category": null,
            "attributes": [],
            "legs": [
                {
                    "id": 5,
                    "accountId": 2,
                    "account": "Current",
                    "assetId": 6,
                    "asset": "GBP",
                    "amount": "-25.5",
                    "workedOut": null,
                    "parts": [],
                    "why": [
                        {
                            "lineId": 5,
                            "standing": "claimed",
                            "description": "Milk",
                            "source": {
                                "id": 1,
                                "kind": "file",
                                "name": "statement.csv",
                                "producedAt": "2026-12-01T00:00:00Z",
                                "strategy": "Bank",
                                "institution": null,
                                "comparison": null,
                                "removed": false
                            },
                            "rows": [
                                {
                                    "sheet": 0,
                                    "row": 3,
                                    "cells": [
                                        {
                                            "column": 0,
                                            "value": "Milk",
                                            "used": true
                                        }
                                    ]
                                }
                            ],
                            "items": []
                        }
                    ]
                },
                {
                    "id": 6,
                    "accountId": 1,
                    "account": "Corner Shop",
                    "assetId": 6,
                    "asset": "GBP",
                    "amount": "25.5",
                    "workedOut": null,
                    "parts": [],
                    "why": [
                        {
                            "lineId": 6,
                            "standing": "claimed",
                            "description": "Milk",
                            "source": {
                                "id": 1,
                                "kind": "file",
                                "name": "statement.csv",
                                "producedAt": "2026-12-01T00:00:00Z",
                                "strategy": "Bank",
                                "institution": null,
                                "comparison": null,
                                "removed": false
                            },
                            "rows": [
                                {
                                    "sheet": 0,
                                    "row": 3,
                                    "cells": [
                                        {
                                            "column": 0,
                                            "value": "Milk",
                                            "used": true
                                        }
                                    ]
                                }
                            ],
                            "items": []
                        }
                    ]
                }
            ],
            "records": [
                {
                    "id": 3,
                    "date": "2024-03-02",
                    "description": "Milk",
                    "source": {
                        "id": 1,
                        "kind": "file",
                        "name": "statement.csv",
                        "producedAt": "2026-12-01T00:00:00Z",
                        "strategy": "Bank",
                        "institution": null,
                        "comparison": null,
                        "removed": false
                    },
                    "lines": [
                        {
                            "id": 5,
                            "standing": "claimed",
                            "account": "Current",
                            "asset": "GBP",
                            "amount": "-25.5",
                            "legId": 5
                        },
                        {
                            "id": 6,
                            "standing": "claimed",
                            "account": "Corner Shop",
                            "asset": "GBP",
                            "amount": "25.5",
                            "legId": 6
                        }
                    ]
                }
            ]
        }
    }
    """.trimIndent()

internal const val SQL_GOLDEN =
    """
    {
        "schemaVersion": 2,
        "data": {
            "columns": [
                "name",
                "missing"
            ],
            "rows": [
                [
                    "Alice Smith",
                    null
                ],
                [
                    "Bob",
                    null
                ]
            ],
            "truncated": false
        }
    }
    """.trimIndent()
