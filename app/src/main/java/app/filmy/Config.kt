package app.filmy

/** Where the streaming server is, and which of its providers to try first. */
object Config {
    /**
     * EDIT THIS before running: your server's address, with http:// or https:// and any port.
     * It is the only place the address is written.
     */
    const val BASE_URL = "https://myserver:5080"

    // Provider ids, in the order they should be tried. The ids are whatever your server calls them.
    // Fill these in, or leave them empty: the app then asks the server on first play and remembers
    // the answer. A list filled in here always wins over the remembered one.
    val animeProviders = listOf(
        "katana",   // multi-audio HLS, widest audio coverage
        "flow",
        "kitty",
        "yuri",
        "buzz",
        "zuri"      // Japanese-only fallback, last
    )

    // Movies. `singularity` is the HD/4K multi-audio primary.
    // `prism` is HEVC — keep it last.
    val movieProviders = listOf(
        "singularity",
        "zephyr",
        "nimbus",
        "flux",
        "orbit-1",
        "orbit-2"
    )

    // TV. `evion` is the movie equivalent of `singularity` for series.
    val tvProviders = listOf(
        "evion",
        "flux",
        "nimbus",
        "comet",
        "citadel",
        "prism"
    )
}
