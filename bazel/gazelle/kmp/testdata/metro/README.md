A Metro graph module (`graph`) depends on, and keeps, every module contributing to one of its graphs' scopes
(`pages/di`), which nothing imports, and exports the modules its graph files import (`pages`), so `app`, which
reads a page off the graph without naming its type, needs no directive. What a graph module imports elsewhere
stays a plain dep.
