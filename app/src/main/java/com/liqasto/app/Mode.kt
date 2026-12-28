package com.liqasto.app

/** What the compass looks for. [filter] is the OpenStreetMap tag to search, in Overpass syntax. */
enum class Mode(
    val filter: String,
    val unnamed: Int,
    val choose: Int,
    val skipClosed: Int,
    val searching: Int,
    val searchFailed: Int,
    val noneFound: Int,
    val noneOpen: Int,
    val compassDescription: Int,
) {
    // To also include e.g. wine shops, use ["shop"~"^(alcohol|wine)$"]
    STORES(
        filter = """["shop"="alcohol"]""",
        unnamed = R.string.unnamed_store,
        choose = R.string.choose_store,
        skipClosed = R.string.skip_closed_stores,
        searching = R.string.searching_stores,
        searchFailed = R.string.search_failed_stores,
        noneFound = R.string.none_found_stores,
        noneOpen = R.string.none_open_stores,
        compassDescription = R.string.compass_description_stores,
    ),
    BARS(
        filter = """["amenity"~"^(bar|pub)$"]""",
        unnamed = R.string.unnamed_bar,
        choose = R.string.choose_bar,
        skipClosed = R.string.skip_closed_bars,
        searching = R.string.searching_bars,
        searchFailed = R.string.search_failed_bars,
        noneFound = R.string.none_found_bars,
        noneOpen = R.string.none_open_bars,
        compassDescription = R.string.compass_description_bars,
    ),
}
