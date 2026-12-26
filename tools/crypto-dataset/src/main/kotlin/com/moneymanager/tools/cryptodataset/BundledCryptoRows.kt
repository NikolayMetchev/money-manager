package com.moneymanager.tools.cryptodataset

/** Every row of `data/coins.tsv`, an alias's among them. The catalogue publishes the list from these. */
val bundledCryptoRows: List<CryptoDatasetEntry> by lazy { parseCryptoDatasetEntries(GeneratedCryptoDataset.COINS_TSV) }
