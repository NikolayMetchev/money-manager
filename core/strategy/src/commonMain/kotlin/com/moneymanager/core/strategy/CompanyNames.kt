package com.moneymanager.core.strategy

/**
 * The end of a company's name, for statements that write a payment to one as they write one to a person. A bank can cut the
 * name short, so it also ends at `LIMI`, and at `LIM` after three words, as Lim is a surname too.
 */
internal const val COMPANY_NAME =
    """"(?i)(?:\\b(?:LTD|LIMI(?:T(?:ED?)?)?|LLP|PLC)|(?:\\S+\\s+){3}LIM)\\.?\\s*$""""
