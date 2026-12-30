package kmp

import "regexp"

// Metro wires a graph from whatever is on its compile classpath, and a graph's accessors hand out types their
// callers never name, so imports alone miss both. A module's main sources say which it is: the graph module
// depends on every module contributing to one of its scopes, and exports what its graph files import.
var (
	graphLine       = regexp.MustCompile(`^@(?:DependencyGraph|GraphExtension)\(\s*(?:scope\s*=\s*)?(\w+)::class`)
	contributesLine = regexp.MustCompile(`^@Contributes(?:To|Binding|IntoSet|IntoMap)\(\s*(?:scope\s*=\s*)?(\w+)::class`)
)

// metroImport is the index entry of the modules contributing to a scope; a colon is in no Kotlin package name.
func metroImport(scope string) string { return "metro:" + scope }
