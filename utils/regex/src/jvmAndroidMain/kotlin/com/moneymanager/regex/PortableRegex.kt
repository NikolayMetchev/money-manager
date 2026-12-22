package com.moneymanager.regex

actual typealias PortableRegex = Regex

actual fun PortableRegex.firstMatch(input: CharSequence): MatchResult? = find(input, 0)

actual fun MatchResult.groupRange(name: String): IntRange? = (groups as MatchNamedGroupCollection)[name]?.range
