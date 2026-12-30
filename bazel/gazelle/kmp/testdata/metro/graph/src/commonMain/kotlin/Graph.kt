package com.example.graph

import com.example.pages.Pages
import dev.zacsweers.metro.DependencyGraph

@DependencyGraph(PageScope::class)
interface Graph {
    val pages: Pages
}
