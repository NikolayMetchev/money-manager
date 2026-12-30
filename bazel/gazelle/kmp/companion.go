package kmp

import (
	"fmt"
	"strings"
)

// companion is one kmp_companion: a module importing `pkg` (or a package in it) also needs `dep`, which no
// import names (a runtime provider, a test runner).
type companion struct {
	pkg string
	dep keepDep
}

func parseCompanion(value string) (companion, error) {
	pkg, rest, _ := strings.Cut(strings.TrimSpace(value), " ")
	if rest == "" {
		return companion{}, fmt.Errorf("%s wants `package label [sourceSet]`, got %q", companionDirective, value)
	}
	dep, err := parseKeepDep(companionDirective, rest)
	return companion{pkg: pkg, dep: dep}, err
}

// withCompanions is c with the companions a rule's imports call for added to its keep deps. `has` says whether
// the rule has the platform a companion joins.
func (c *kmpConfig) withCompanions(imports map[string]map[string]bool, test bool, has func(platform string) bool) *kmpConfig {
	out := *c
	out.keepDeps = append([]keepDep(nil), c.keepDeps...)
	for _, companion := range c.companions {
		if companion.dep.test == test && has(companion.dep.platform) && importsPackage(imports, companion.pkg) {
			out.keepDeps = append(out.keepDeps, companion.dep)
		}
	}
	return &out
}

func importsPackage(imports map[string]map[string]bool, pkg string) bool {
	for _, names := range imports {
		for name := range names {
			if strings.HasPrefix(name, pkg+".") {
				return true
			}
		}
	}
	return false
}
