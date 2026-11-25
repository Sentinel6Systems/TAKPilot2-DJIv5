package com.dji.sdk.sample.takpilot2

import android.content.Context

/**
 * Map styles. The original mapbox:// styles need a Mapbox token; TAKPilot2 replaces them
 * with free, self-contained MapLibre raster styles (inline JSON) backed by open tile
 * sources — no API key required.
 *
 * setStyle(String) accepts a full style-JSON document, so each constant below IS the style.
 */
object MaplibreStyle {

    // Street map: OpenStreetMap standard raster tiles.
    const val MAPBOX_STREETS = """
{
  "version": 8,
  "sources": {
    "osm": {
      "type": "raster",
      "tiles": ["https://a.tile.openstreetmap.org/{z}/{x}/{y}.png",
                "https://b.tile.openstreetmap.org/{z}/{x}/{y}.png",
                "https://c.tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "attribution": "© OpenStreetMap contributors",
      "maxzoom": 19
    }
  },
  "layers": [
    { "id": "background", "type": "background", "paint": { "background-color": "#1a1a1a" } },
    { "id": "osm", "type": "raster", "source": "osm" }
  ]
}
"""

    // Satellite + streets: Esri imagery with a translucent OSM road/label overlay.
    const val SATELLITE_STREETS = """
{
  "version": 8,
  "sources": {
    "sat": {
      "type": "raster",
      "tiles": ["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],
      "tileSize": 256, "maxzoom": 19
    },
    "osm": {
      "type": "raster",
      "tiles": ["https://a.tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256, "maxzoom": 19,
      "attribution": "© OpenStreetMap contributors, © Esri"
    }
  },
  "layers": [
    { "id": "background", "type": "background", "paint": { "background-color": "#000000" } },
    { "id": "sat", "type": "raster", "source": "sat" },
    { "id": "osm", "type": "raster", "source": "osm", "paint": { "raster-opacity": 0.35 } }
  ]
}
"""

    /**
     * The tiles of the custom map that are saved on the controller. See [CustomMapTiles].
     *
     * @param template a `file://` address with {z}, {x} and {y}.
     * @param maxZoom the highest zoom that was saved. Above it the map engine enlarges these
     *   tiles, so a view with no network is soft and not empty.
     * @param bounds west, south, east, north. The engine does not ask for a tile outside them,
     *   so it does not look for files that are not there.
     */
    data class Local(val template: String, val maxZoom: Int, val bounds: List<Double>)

    /** Pilot-supplied custom raster XYZ tile source (Pre-Flight Setup → Map Display → Custom),
     *  e.g. a self-hosted MapTiler/TileServer endpoint. Same structure as the constants above.
     *
     *  THE TILE SIZE STAYS 256, ALSO FOR A SERVER THAT SENDS 512-PIXEL TILES. The map engine
     *  then asks one zoom level higher and draws each tile at half its pixels, which is sharp
     *  on this controller's dense screen. [CustomMapTiles.TOP_ZOOM] follows from this.
     *
     *  [local], when given, is drawn UNDER the online tiles (design decision). With a
     *  network the online map covers it. With no network the online tiles do not come and the
     *  saved ones show. The other order would cover a sharp online map with a soft saved one. */
    fun custom(tileUrlTemplate: String, local: Local? = null): String {
        val localSource = if (local == null) "" else """
    "saved": {
      "type": "raster",
      "tiles": ["${jsonEscape(local.template)}"],
      "tileSize": 256,
      "minzoom": ${CustomMapTiles.BASE_ZOOM},
      "maxzoom": ${local.maxZoom},
      "bounds": [${local.bounds.joinToString(", ")}]
    },"""
        val localLayer = if (local == null) "" else """
    { "id": "saved", "type": "raster", "source": "saved" },"""
        return """
{
  "version": 8,
  "sources": {$localSource
    "custom": {
      "type": "raster",
      "tiles": ["${jsonEscape(tileUrlTemplate)}"],
      "tileSize": 256,
      "maxzoom": 19
    }
  },
  "layers": [
    { "id": "background", "type": "background", "paint": { "background-color": "#000000" } },$localLayer
    { "id": "custom", "type": "raster", "source": "custom" }
  ]
}
"""
    }

    /**
     * Escapes a string for embedding in the style JSON.
     *
     * Without this the pilot's tile URL is interpolated raw. A single `"` or `\` in it — a typo, or a
     * pasted URL with an escaped character — produced malformed JSON, MapLibre refused the whole
     * style, and THE MAP WENT BLANK with nothing to say why. The pilot has no way to connect a
     * dead map to a character they typed into a settings field two screens away.
     */
    private fun jsonEscape(s: String): String = buildString(s.length + 8) {
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }

    /**
     * Checks a pilot-entered tile URL, returning a plain-sentence problem or null if it is fine.
     *
     * Without this nothing validates the URL. Two failures both end as a blank map with no explanation —
     * an `http://` URL, which this app's own network policy blocks at request time (targetSdk 35
     * disallows cleartext by default), and a URL missing the XYZ placeholders, which can never
     * resolve to a tile. Both are caught here, at the moment the pilot can still fix them.
     */
    fun validateCustomUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "Type the address of your map server."
        if (url.startsWith("http://", ignoreCase = true)) {
            return "The address must start with https://. This controller blocks http, and the map would stay empty."
        }
        if (!url.startsWith("https://", ignoreCase = true)) {
            return "The address must start with https://"
        }
        val missing = listOf("{z}", "{x}", "{y}").filterNot { url.contains(it, ignoreCase = true) }
        if (missing.isNotEmpty()) {
            return "The address must contain ${missing.joinToString(" and ")}, " +
                "for example https://example.com/tiles/{z}/{x}/{y}.png"
        }
        return null
    }

    private const val PREFS = "takpilot2_tak"
    private const val KEY_STYLE = "map_style"       // "street" | "hybrid" | "custom"
    private const val KEY_CUSTOM_URL = "map_custom_url"

    fun savedStyleChoice(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STYLE, "street") ?: "street"

    fun savedCustomUrl(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM_URL, "") ?: ""

    fun saveStyleChoice(context: Context, choice: String, customUrl: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STYLE, choice)
            .putString(KEY_CUSTOM_URL, customUrl.trim())
            .apply()
    }

    /** The downloaded tiles for [url], when there are any for that address. */
    private fun savedLocal(context: Context, url: String): Local? {
        val template = CustomMapTiles.localTemplateFor(context, url) ?: return null
        val saved = CustomMapTiles.saved(context) ?: return null
        val b = saved.bounds
        return Local(template, saved.maxZoom, listOf(b.west, b.south, b.east, b.north))
    }

    /** Resolves the pilot's saved map-style choice (Pre-Flight Setup → Map Display) to the
     *  actual style JSON to pass to setStyle(). Falls back to hybrid (the pre-existing default)
     *  for "custom" with no URL saved yet, rather than requesting an empty tile source. */
    fun selectedStyleJson(context: Context): String = when (savedStyleChoice(context)) {
        "street" -> MAPBOX_STREETS
        "custom" -> savedCustomUrl(context).let { url ->
            if (url.isBlank()) SATELLITE_STREETS else custom(url, savedLocal(context, url))
        }
        else -> SATELLITE_STREETS
    }
}
