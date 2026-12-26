# R8 rules for MoneyManager Android application

# Keep Android entry point
-keep class com.moneymanager.screens.android.MainActivity { *; }

# Suppress warnings for Android platform internals referenced by libres plurals
-dontwarn libcore.icu.NativePluralRules
# kotlinx-datetime's JVM TimeZone.toString() names the zone database's version through ZoneRulesProvider, which
# Android lacks. Nothing here prints a TimeZone (use its id), so the call is never reached.
-dontwarn java.time.zone.ZoneRulesProvider
