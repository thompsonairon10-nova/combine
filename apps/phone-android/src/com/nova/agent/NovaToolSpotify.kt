package com.nova.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * NovaToolSpotify — vc118-B Track C3: the `spotify` tool,
 * one operation-enum tool over the Spotify door
 * (NovaSettingsSpotify), in the NovaMessenger / NovaMail
 * mould (Track D §2.3: per-operation tools are
 * arithmetically impossible against the seat budget; one
 * tool per connector is the ruled shape).
 *
 * THE CENSUS (Track E §3.3, fixture-pinned): exactly 36
 * operations — 16 read / 20 write. Track E's table is the
 * ceiling: nothing beyond it is offered. The 20 writes are
 * Track E's W1–W20 rows with the direction merges named
 * here so the count is auditable: W17 (follow / unfollow a
 * playlist) is the single op [Op.playlist_follow] carrying
 * a boolean `follow` argument; W18 + W19 (save to / remove
 * from the library) are the single op [Op.library_modify]
 * carrying a boolean `save` argument; W20 (follow /
 * unfollow artists or users) is the single op [Op.follow]
 * with the `follow` boolean. W3 stays two ops ([Op.next],
 * [Op.previous]) because the gate pin names them
 * separately; the library merge is what lands the census
 * on exactly 20. Every other Track E row is its own op,
 * in table order.
 *
 * DISCIPLINE:
 *  - Not CONNECTED → NovaConnectorTools' refusal, returned
 *    before anything else, with ZERO network (the door seam
 *    is the only read). An unknown operation meets the
 *    refusal naming the real set, also before the door
 *    check's network — there is never any.
 *  - GATE PINS (the pure cap table, [capFor]): the ten
 *    playback-control ops are UNGATED (they steer the
 *    user's own listening, reversibly, in the moment); the
 *    ten content writes (playlists, library, follows, cover)
 *    gate NovaGate.awaitApproval("messages", label) BEFORE
 *    any HTTP — the shipped messages cap, the mail shape,
 *    no new capability.
 *  - The access token is taken live through
 *    NovaConnectorDoor.liveRecord with the door's refresh
 *    lambda, so an expired token is refreshed once by the
 *    platform before the call, never sent stale.
 *  - ERROR HONESTY: a 403 on a playback op reads "Spotify
 *    refused — playback control needs your Premium and an
 *    active device" with Spotify's own message relayed; a
 *    404 on a playback op names the missing active device
 *    plainly; a 401 re-verifies the door ONCE and reports
 *    that outcome instead of retrying blind; a 429 names
 *    the rate limit. Success claims only what the response
 *    names.
 *  - RESULTS are compact and capped: lists show at most
 *    [MAX_ITEMS] rows and every result is cut at
 *    [RESULT_CAP] chars — and every cut is NAMED in the
 *    result, never silent.
 *
 * TRANSPORT: GET / POST-JSON ride the platform's
 * ConnectorHttp; PUT / DELETE / the cover image's
 * image/jpeg PUT ride the tree's HttpURLConnection idiom
 * (the C0 contract's ConnectorHttp carries get / postJson /
 * postForm only) — both behind the one [call] seam, which
 * the fixture seam [transportOverride] replaces whole.
 *
 * STEPPING (sibling convention): this executor emits NO
 * NovaSteps step itself — stepping belongs to the dispatch
 * branch in NovaChat.executeTool (PATCHES.md packet).
 */
object NovaToolSpotify {

    const val API_BASE = "https://api.spotify.com/v1"

    /** Rows a list result shows before the named cut. */
    const val MAX_ITEMS = 25

    /** The result cap, in chars — a cut at it is named. */
    const val RESULT_CAP = 6_000

    // ================= the operation census =================

    enum class Kind { READ, WRITE }

    /**
     * The 36 operations, in Track E §3.3 table order (reads
     * R1–R16, then writes W1–W20). [label] is the plain-words
     * name the gate card and the step carry.
     */
    enum class Op(val label: String, val kind: Kind) {
        // ---- reads (16) ----
        profile("your Spotify profile", Kind.READ),
        playback_state("the playback state", Kind.READ),
        currently_playing("what is playing now", Kind.READ),
        devices("your Spotify devices", Kind.READ),
        queue("your playback queue", Kind.READ),
        my_playlists("your playlists", Kind.READ),
        playlist("a playlist", Kind.READ),
        library("your saved library", Kind.READ),
        library_check("whether items are saved", Kind.READ),
        recently_played("your recently played tracks", Kind.READ),
        top("your top artists or tracks", Kind.READ),
        search("Spotify search", Kind.READ),
        catalogue("catalogue details", Kind.READ),
        followed_artists("the artists you follow", Kind.READ),
        follow_check("whether you follow them", Kind.READ),
        show("a show or episode", Kind.READ),
        // ---- writes (20) ----
        play("start playback", Kind.WRITE),
        pause("pause playback", Kind.WRITE),
        next("skip to the next track", Kind.WRITE),
        previous("skip to the previous track", Kind.WRITE),
        seek("seek in the track", Kind.WRITE),
        volume("set the volume", Kind.WRITE),
        shuffle("set shuffle", Kind.WRITE),
        repeat("set repeat", Kind.WRITE),
        transfer("transfer playback", Kind.WRITE),
        queue_add("add to the queue", Kind.WRITE),
        playlist_create("create a playlist", Kind.WRITE),
        playlist_edit("edit a playlist", Kind.WRITE),
        playlist_add("add items to a playlist", Kind.WRITE),
        playlist_remove("remove items from a playlist", Kind.WRITE),
        playlist_reorder("reorder a playlist", Kind.WRITE),
        playlist_replace("replace a playlist's items", Kind.WRITE),
        playlist_cover("set a playlist's cover image", Kind.WRITE),
        playlist_follow("follow or unfollow a playlist", Kind.WRITE),
        library_modify("save to or remove from your library", Kind.WRITE),
        follow("follow or unfollow artists or users", Kind.WRITE),
    }

    val OPS: List<Op> = Op.values().toList()
    val READ_OPS: List<Op> = OPS.filter { it.kind == Kind.READ }
    val WRITE_OPS: List<Op> = OPS.filter { it.kind == Kind.WRITE }

    /** The ten playback-control ops — UNGATED (Track C3 gate
     *  pins): steering the user's own listening. */
    val PLAYBACK_OPS: Set<Op> = setOf(
        Op.play, Op.pause, Op.next, Op.previous, Op.seek,
        Op.volume, Op.shuffle, Op.repeat, Op.transfer, Op.queue_add
    )

    /** The ten content writes — gated under "messages". */
    val CONTENT_WRITE_OPS: Set<Op> = setOf(
        Op.playlist_create, Op.playlist_edit, Op.playlist_add, Op.playlist_remove,
        Op.playlist_reorder, Op.playlist_replace, Op.playlist_cover, Op.playlist_follow,
        Op.library_modify, Op.follow
    )

    /**
     * The cap table, pure and fixture-pinned: the gate
     * capability a write must clear before any HTTP, or null
     * when the op is ungated (every read, and the playback
     * set). Content writes ride the shipped "messages" cap
     * ("Sending messages & email") — publishing-shaped
     * changes to the user's account ask first, exactly as
     * sends do.
     */
    fun capFor(op: Op): String? = when {
        op.kind == Kind.READ -> null
        op in PLAYBACK_OPS -> null
        op in CONTENT_WRITE_OPS -> "messages"
        else -> "messages" // fail closed: an unclassified write gates
    }

    fun opNamed(name: String): Op? = try {
        Op.valueOf(name)
    } catch (e: Exception) {
        null
    }

    // ================= schema builders =================

    const val SPOTIFY_TOOL_DESC =
        "Work the user's Spotify account (their own sign-in; playback control needs their Premium and an active device). operation is one of 36: reads — profile, playback_state, currently_playing, devices, queue, my_playlists, playlist (id), library (kind tracks/albums/episodes), library_check (kind + ids), recently_played, top (kind artists/tracks), search (query; type optional), catalogue (kind track/album/artist + id), followed_artists, follow_check (kind artist/user/playlist + ids; playlist kind takes the playlist id in id and the user id in ids), show (kind show/episode + id, with playback position); writes — play, pause, next, previous, seek (position_ms), volume (volume_percent 0-100), shuffle (state true/false), repeat (state track/context/off), transfer (device_id), queue_add (uri), playlist_create (name; public, description), playlist_edit (id; name, public, description), playlist_add (id + uris), playlist_remove (id + uris), playlist_reorder (id; range_start, insert_before, range_length), playlist_replace (id + uris), playlist_cover (id + image as base64 JPEG), playlist_follow (id; follow true/false), library_modify (kind + ids; save true to save, false to remove), follow (kind artist/user + ids; follow true/false). Playlist/library/follow writes ask first under Sending messages & email; playback control does not ask. Results are capped; cuts are named."

    private fun strOa(desc: String): JSONObject = NovaToolSchema.strOa(desc)
    private fun strG(): JSONObject = NovaToolSchema.strG()
    private fun intOa(desc: String): JSONObject = NovaToolSchema.intOa(desc)
    private fun intG(): JSONObject = NovaToolSchema.intG()
    private fun boolOa(desc: String): JSONObject = NovaToolSchema.boolOa(desc)
    private fun boolG(): JSONObject = NovaToolSchema.boolG()

    private fun opEnumOa(): JSONObject = JSONObject().put("type", "string")
        .put("description", "The operation to run.")
        .put("enum", JSONArray().apply { for (op in OPS) put(op.name) })

    private fun opEnumG(): JSONObject = JSONObject().put("type", "STRING")
        .put("enum", JSONArray().apply { for (op in OPS) put(op.name) })

    fun toolOaSpotify(): JSONObject {
        val props = JSONObject()
            .put("operation", opEnumOa())
            .put("kind", strOa("Selects the family: library/library_check/library_modify take tracks, albums or episodes; top takes artists or tracks; catalogue takes track, album or artist; follow/follow_check take artist or user (follow_check also playlist); show takes show or episode."))
            .put("id", strOa("The Spotify id the operation works on (playlist, track, album, artist, show or episode), as a previous result named it."))
            .put("ids", strOa("Comma-separated Spotify ids, for the check / save / remove / follow operations."))
            .put("query", strOa("For search: the words to search for."))
            .put("type", strOa("For search: what to search — track, album, artist, playlist, episode, or a comma list. Default is all of them."))
            .put("limit", intOa("How many rows to ask for (default 20, max 50; results show at most 25)."))
            .put("uri", strOa("One Spotify URI (spotify:track:…) for queue_add, or the context_uri for play."))
            .put("uris", strOa("Comma-separated Spotify URIs for playlist_add / playlist_replace / playlist_remove, or the tracks for play."))
            .put("name", strOa("For playlist_create / playlist_edit: the playlist name."))
            .put("description", strOa("For playlist_create / playlist_edit: the playlist description."))
            .put("public", boolOa("For playlist_create / playlist_edit: whether the playlist is public."))
            .put("device_id", strOa("The device id (from devices) for play / transfer."))
            .put("position_ms", intOa("For seek: the position in milliseconds. For play: where to start."))
            .put("volume_percent", intOa("For volume: 0 to 100."))
            .put("state", strOa("For shuffle: \"true\" or \"false\". For repeat: track, context or off."))
            .put("range_start", intOa("For playlist_reorder: the index of the first item to move."))
            .put("insert_before", intOa("For playlist_reorder: the index to insert before."))
            .put("range_length", intOa("For playlist_reorder: how many items to move (default 1)."))
            .put("image", strOa("For playlist_cover: the JPEG image as base64."))
            .put("follow", boolOa("For follow / playlist_follow: true to follow, false to unfollow. Default true."))
            .put("save", boolOa("For library_modify: true to save to the library, false to remove from it. Default true."))
        val params = JSONObject().put("type", "object").put("properties", props)
            .put("required", JSONArray().put("operation"))
        return JSONObject().put("type", "function").put(
            "function", JSONObject().put("name", "spotify").put("description", SPOTIFY_TOOL_DESC).put("parameters", params)
        )
    }

    fun toolGSpotify(): JSONObject {
        val props = JSONObject()
            .put("operation", opEnumG())
            .put("kind", strG())
            .put("id", strG())
            .put("ids", strG())
            .put("query", strG())
            .put("type", strG())
            .put("limit", intG())
            .put("uri", strG())
            .put("uris", strG())
            .put("name", strG())
            .put("description", strG())
            .put("public", boolG())
            .put("device_id", strG())
            .put("position_ms", intG())
            .put("volume_percent", intG())
            .put("state", strG())
            .put("range_start", intG())
            .put("insert_before", intG())
            .put("range_length", intG())
            .put("image", strG())
            .put("follow", boolG())
            .put("save", boolG())
        val params = JSONObject().put("type", "OBJECT").put("properties", props)
            .put("required", JSONArray().put("operation"))
        return JSONObject().put("name", "spotify").put("description", SPOTIFY_TOOL_DESC).put("parameters", params)
    }

    // ================= pure helpers =================

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** A comma-separated argument as a clean list. Pure. */
    fun splitList(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Ids from the args: the `ids` list, or the single `id`. Pure. */
    fun idsFrom(args: JSONObject): List<String> {
        val fromIds = splitList(args.optString("ids", ""))
        if (fromIds.isNotEmpty()) return fromIds
        val single = args.optString("id", "").trim()
        return if (single.isNotEmpty()) listOf(single) else emptyList()
    }

    /** URIs from the args: the `uris` list, or the single `uri`. Pure. */
    fun urisFrom(args: JSONObject): List<String> {
        val arr = args.optJSONArray("uris")
        if (arr != null) {
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim()
                if (v.isNotEmpty()) out.add(v)
            }
            if (out.isNotEmpty()) return out
        }
        val fromUris = splitList(args.optString("uris", ""))
        if (fromUris.isNotEmpty()) return fromUris
        val single = args.optString("uri", "").trim()
        return if (single.isNotEmpty()) listOf(single) else emptyList()
    }

    private fun limitOf(args: JSONObject): Int = args.optInt("limit", 20).coerceIn(1, 50)

    /** A result at the cap, or cut at the cap with the cut
     *  named. Pure. */
    fun capResult(text: String): String =
        if (text.length > RESULT_CAP)
            text.substring(0, RESULT_CAP) + "\n[… result cut at $RESULT_CAP of ${text.length} chars — the rest is not in this result]"
        else text

    // ================= request building (pure) =================

    /** One Spotify call, fully described: method, path under
     *  [API_BASE] (query included), and the body — a JSON
     *  string, the raw base64 image for the cover PUT, or
     *  null for no body. [contentType] is what the body
     *  rides as. */
    data class Req(val method: String, val path: String, val body: String?, val contentType: String = "application/json")

    /** A missing-argument refusal for [op], or null when the
     *  args carry what the operation needs. Pure — checked
     *  before the gate and before any HTTP. */
    fun missingArgRefusal(op: Op, args: JSONObject): String? {
        fun noId(what: String) = "Spotify ${op.name} not run — no $what was given. Nothing was sent to Spotify."
        return when (op) {
            Op.playlist, Op.playlist_edit, Op.playlist_add, Op.playlist_remove,
            Op.playlist_reorder, Op.playlist_replace, Op.playlist_cover, Op.playlist_follow ->
                if (args.optString("id", "").isBlank()) noId("playlist id — take one from a my_playlists or search result") else null
            Op.catalogue, Op.show ->
                if (args.optString("id", "").isBlank()) noId("id — take one from a search or list result") else null
            Op.search ->
                if (args.optString("query", "").isBlank()) "Spotify search not run — no query was given. Nothing was sent to Spotify." else null
            Op.library_check, Op.library_modify, Op.follow ->
                if (idsFrom(args).isEmpty()) noId("ids — name the Spotify ids to work on") else null
            Op.follow_check ->
                if (idsFrom(args).isEmpty()) noId("ids — name the Spotify ids to check") else null
            Op.queue_add ->
                if (urisFrom(args).isEmpty()) "Spotify queue_add not run — no uri was given. Nothing was sent to Spotify." else null
            Op.playlist_create ->
                if (args.optString("name", "").isBlank()) "Spotify playlist_create not run — no playlist name was given. Nothing was sent to Spotify." else null
            Op.playlist_add, Op.playlist_replace ->
                if (urisFrom(args).isEmpty()) "Spotify ${op.name} not run — no uris were given. Nothing was sent to Spotify." else null
            Op.transfer ->
                if (args.optString("device_id", "").isBlank()) noId("device_id — take one from a devices result") else null
            Op.seek ->
                if (!args.has("position_ms")) "Spotify seek not run — no position_ms was given. Nothing was sent to Spotify." else null
            Op.volume ->
                if (!args.has("volume_percent")) "Spotify volume not run — no volume_percent was given. Nothing was sent to Spotify." else null
            Op.repeat ->
                if (args.optString("state", "") !in listOf("track", "context", "off")) "Spotify repeat not run — state must be track, context or off. Nothing was sent to Spotify." else null
            else -> null
        }
    }

    /** The request for an operation, pure: Track E §3.3's
     *  endpoints under api.spotify.com/v1. Assumes
     *  [missingArgRefusal] already passed. */
    fun requestFor(op: Op, args: JSONObject): Req {
        val limit = limitOf(args)
        val id = enc(args.optString("id", "").trim())
        val kind = args.optString("kind", "").trim().lowercase()
        val ids = idsFrom(args).joinToString(",") { enc(it) }
        val deviceQ = args.optString("device_id", "").trim()
            .let { if (it.isEmpty()) "" else "?device_id=${enc(it)}" }
        return when (op) {
            Op.profile -> Req("GET", "/me", null)
            Op.playback_state -> Req("GET", "/me/player", null)
            Op.currently_playing -> Req("GET", "/me/player/currently-playing", null)
            Op.devices -> Req("GET", "/me/player/devices", null)
            Op.queue -> Req("GET", "/me/player/queue", null)
            Op.my_playlists -> Req("GET", "/me/playlists?limit=$limit", null)
            Op.playlist -> Req("GET", "/playlists/$id", null)
            Op.library -> Req(
                "GET",
                "/me/" + (when (kind) {
                    "albums" -> "albums"
                    "episodes" -> "episodes"
                    else -> "tracks"
                }) + "?limit=$limit", null
            )
            Op.library_check -> Req(
                "GET",
                "/me/" + (when (kind) {
                    "albums" -> "albums"
                    "episodes" -> "episodes"
                    else -> "tracks"
                }) + "/contains?ids=$ids", null
            )
            Op.recently_played -> Req("GET", "/me/player/recently-played?limit=$limit", null)
            Op.top -> Req(
                "GET",
                "/me/top/" + (if (kind == "tracks") "tracks" else "artists") + "?limit=$limit", null
            )
            Op.search -> {
                val type = args.optString("type", "").trim()
                    .ifEmpty { "track,album,artist,playlist,episode" }
                Req("GET", "/search?q=${enc(args.optString("query", ""))}&type=${enc(type)}&limit=$limit", null)
            }
            Op.catalogue -> Req(
                "GET",
                "/" + (when (kind) {
                    "album" -> "albums"
                    "artist" -> "artists"
                    else -> "tracks"
                }) + "/$id", null
            )
            Op.followed_artists -> Req("GET", "/me/following?type=artist&limit=$limit", null)
            Op.follow_check -> when (kind) {
                "playlist" -> Req("GET", "/playlists/$id/followers/contains?ids=$ids", null)
                "user" -> Req("GET", "/me/following/contains?type=user&ids=$ids", null)
                else -> Req("GET", "/me/following/contains?type=artist&ids=$ids", null)
            }
            Op.show -> Req(
                "GET",
                "/" + (if (kind == "episode") "episodes" else "shows") + "/$id", null
            )
            Op.play -> {
                val body = JSONObject()
                val uris = urisFrom(args)
                val ctx = args.optString("uri", "").trim()
                if (uris.size > 1 || (uris.size == 1 && ctx != uris[0])) {
                    body.put("uris", JSONArray(uris))
                } else if (ctx.isNotEmpty()) {
                    body.put("context_uri", ctx)
                }
                if (args.has("position_ms")) body.put("position_ms", args.optInt("position_ms", 0))
                Req("PUT", "/me/player/play$deviceQ", if (body.length() > 0) body.toString() else null)
            }
            Op.pause -> Req("PUT", "/me/player/pause$deviceQ", null)
            Op.next -> Req("POST", "/me/player/next$deviceQ", null)
            Op.previous -> Req("POST", "/me/player/previous$deviceQ", null)
            Op.seek -> Req("PUT", "/me/player/seek?position_ms=${args.optInt("position_ms", 0)}", null)
            Op.volume -> Req("PUT", "/me/player/volume?volume_percent=${args.optInt("volume_percent", 50).coerceIn(0, 100)}", null)
            Op.shuffle -> Req("PUT", "/me/player/shuffle?state=${if (args.optString("state", "true") == "false") "false" else "true"}", null)
            Op.repeat -> Req("PUT", "/me/player/repeat?state=${enc(args.optString("state", "off"))}", null)
            Op.transfer -> Req(
                "PUT", "/me/player",
                JSONObject().put("device_ids", JSONArray(listOf(args.optString("device_id", "").trim()))).toString()
            )
            Op.queue_add -> Req("POST", "/me/player/queue?uri=${enc(urisFrom(args).firstOrNull() ?: "")}${
                if (deviceQ.isEmpty()) "" else "&device_id=${enc(args.optString("device_id", "").trim())}"
            }", null)
            Op.playlist_create -> {
                val body = JSONObject().put("name", args.optString("name", ""))
                if (args.has("public")) body.put("public", args.optBoolean("public", true))
                val d = args.optString("description", "")
                if (d.isNotEmpty()) body.put("description", d)
                Req("POST", "/me/playlists", body.toString())
            }
            Op.playlist_edit -> {
                val body = JSONObject()
                if (args.has("name")) body.put("name", args.optString("name", ""))
                if (args.has("public")) body.put("public", args.optBoolean("public", true))
                if (args.has("description")) body.put("description", args.optString("description", ""))
                Req("PUT", "/playlists/$id", body.toString())
            }
            Op.playlist_add -> Req(
                "POST", "/playlists/$id/tracks",
                JSONObject().put("uris", JSONArray(urisFrom(args))).toString()
            )
            Op.playlist_remove -> Req(
                "DELETE", "/playlists/$id/tracks",
                JSONObject().put(
                    "tracks",
                    JSONArray().apply { for (u in urisFrom(args)) put(JSONObject().put("uri", u)) }
                ).toString()
            )
            Op.playlist_reorder -> {
                val body = JSONObject()
                    .put("range_start", args.optInt("range_start", 0))
                    .put("insert_before", args.optInt("insert_before", 0))
                if (args.has("range_length")) body.put("range_length", args.optInt("range_length", 1))
                Req("PUT", "/playlists/$id/tracks", body.toString())
            }
            Op.playlist_replace -> Req(
                "PUT", "/playlists/$id/tracks",
                JSONObject().put("uris", JSONArray(urisFrom(args))).toString()
            )
            Op.playlist_cover -> Req("PUT", "/playlists/$id/images", args.optString("image", ""), "image/jpeg")
            Op.playlist_follow -> Req(
                if (args.optBoolean("follow", true)) "PUT" else "DELETE",
                "/playlists/$id/followers", null
            )
            Op.library_modify -> Req(
                if (args.optBoolean("save", true)) "PUT" else "DELETE",
                "/me/" + (when (kind) {
                    "albums" -> "albums"
                    "episodes" -> "episodes"
                    else -> "tracks"
                }) + "?ids=$ids", null
            )
            Op.follow -> Req(
                if (args.optBoolean("follow", true)) "PUT" else "DELETE",
                "/me/following?type=" + (if (kind == "user") "user" else "artist") + "&ids=$ids", null
            )
        }
    }

    // ================= pure formatters + error honesty =================

    private fun artistsOf(o: JSONObject): String {
        val arr = o.optJSONArray("artists") ?: return ""
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i)?.optString("name", "") ?: ""
            if (n.isNotEmpty()) out.add(n)
        }
        return out.joinToString(", ")
    }

    /** One track as a line: "Name — Artist (Album)". Handles
     *  the bare track and the {track:{…}} wrapper. Pure. */
    fun trackLine(o: JSONObject): String {
        val t = o.optJSONObject("track") ?: o
        val name = t.optString("name", "").ifEmpty { "(untitled)" }
        val artists = artistsOf(t)
        val album = t.optJSONObject("album")?.optString("name", "") ?: ""
        val sb = StringBuilder(name)
        if (artists.isNotEmpty()) sb.append(" — ").append(artists)
        if (album.isNotEmpty()) sb.append(" (").append(album).append(")")
        return sb.toString()
    }

    private fun msToMinSec(ms: Long): String {
        val s = ms / 1000
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** The items array of a list-shaped body: a top-level
     *  "items", or the first named section carrying one
     *  (search sections, the followed-artists shape). */
    private fun itemsOf(root: JSONObject): JSONArray? {
        root.optJSONArray("items")?.let { return it }
        for (k in listOf("tracks", "albums", "artists", "playlists", "episodes", "shows")) {
            val sec = root.optJSONObject(k) ?: continue
            sec.optJSONArray("items")?.let { return it }
        }
        root.optJSONObject("artists")?.optJSONArray("items")?.let { return it }
        return null
    }

    /** A list result, capped with the cut named. Pure. */
    fun formatItems(head: String, items: JSONArray, line: (JSONObject) -> String): String {
        val total = items.length()
        val shown = minOf(total, MAX_ITEMS)
        val sb = StringBuilder(head)
        for (i in 0 until shown) {
            val o = items.optJSONObject(i) ?: continue
            sb.append("\n").append(i + 1).append(". ").append(line(o))
        }
        if (total > shown) sb.append("\n[… and ${total - shown} more — cut at $MAX_ITEMS rows]")
        if (total == 0) sb.append("\n(nothing here)")
        return capResult(sb.toString())
    }

    private fun playlistLine(o: JSONObject): String {
        val name = o.optString("name", "").ifEmpty { "(untitled playlist)" }
        val owner = o.optJSONObject("owner")?.optString("display_name", "") ?: ""
        val count = o.optJSONObject("tracks")?.optInt("total", -1) ?: -1
        val sb = StringBuilder(name)
        if (owner.isNotEmpty()) sb.append(" — by ").append(owner)
        if (count >= 0) sb.append(" · $count track(s)")
        val pid = o.optString("id", "")
        if (pid.isNotEmpty()) sb.append(" · id: ").append(pid)
        return sb.toString()
    }

    private fun namedLine(o: JSONObject): String {
        val name = o.optString("name", "").ifEmpty { "(unnamed)" }
        val nid = o.optString("id", "")
        val artists = artistsOf(o)
        val sb = StringBuilder(name)
        if (artists.isNotEmpty()) sb.append(" — ").append(artists)
        if (nid.isNotEmpty()) sb.append(" · id: ").append(nid)
        return sb.toString()
    }

    /** Spotify's own plain failure message from a body, or "". */
    fun providerMessage(body: String): String = NovaSettingsSpotify.providerMessage(body)

    /**
     * The failure wording for a non-2xx answer, pure and
     * fixture-shaped: playback ops get the Premium +
     * active-device truth on 403 and the no-active-device
     * truth on 404; Spotify's own message is always relayed
     * when the body carries one. (401 never reaches here —
     * the executor re-verifies the door once instead.)
     */
    fun spotifyError(op: Op, code: Int, body: String): String {
        val msg = providerMessage(body)
        val relay = if (msg.isEmpty()) "" else " Spotify said: $msg"
        val playback = op in PLAYBACK_OPS
        return when {
            code == 403 && playback ->
                "Spotify refused — playback control needs your Premium and an active device.$relay"
            code == 403 ->
                "Spotify refused that change (HTTP 403).$relay"
            code == 404 && playback ->
                "Spotify found no active device to command (HTTP 404) — open Spotify on a phone, computer or speaker first, then ask again.$relay"
            code == 404 ->
                "Spotify found nothing with that id (HTTP 404).$relay"
            code == 429 ->
                "Spotify rate limit (HTTP 429) — try again later.$relay"
            else -> "Spotify answered HTTP $code.$relay"
        }
    }

    /** A read result from a 2xx body, per operation. Pure. */
    fun formatRead(op: Op, args: JSONObject, body: String): String {
        if (body.isBlank()) return "Spotify ${op.name}: done — Spotify returned no content."
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return "Spotify ${op.name}: Spotify answered, but the response could not be read."
        }
        return when (op) {
            Op.profile -> {
                val name = root.optString("display_name", "").ifEmpty { root.optString("id", "") }
                val product = root.optString("product", "")
                val email = root.optString("email", "")
                val followers = root.optJSONObject("followers")?.optInt("total", -1) ?: -1
                val sb = StringBuilder("Spotify profile: $name")
                if (product.isNotEmpty()) sb.append(" ($product)")
                if (email.isNotEmpty()) sb.append(" · ").append(email)
                if (followers >= 0) sb.append(" · $followers follower(s)")
                sb.toString()
            }
            Op.playback_state, Op.currently_playing -> {
                val item = root.optJSONObject("item")
                val device = root.optJSONObject("device")
                val sb = StringBuilder()
                if (item == null) {
                    sb.append("Spotify: nothing is playing right now")
                } else {
                    sb.append(if (root.optBoolean("is_playing", false)) "Spotify is playing: " else "Spotify is paused on: ")
                    sb.append(trackLine(item))
                    val dur = item.optLong("duration_ms", 0)
                    val prog = root.optLong("progress_ms", 0)
                    if (dur > 0) sb.append(" · ").append(msToMinSec(prog)).append(" of ").append(msToMinSec(dur))
                }
                if (device != null && device.optString("name", "").isNotEmpty()) {
                    sb.append(" · on ").append(device.optString("name", ""))
                }
                sb.toString()
            }
            Op.devices -> {
                val arr = root.optJSONArray("devices") ?: JSONArray()
                val sb = StringBuilder("Spotify devices — ${arr.length()}:")
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    sb.append("\n").append(i + 1).append(". ").append(d.optString("name", "(unnamed device)"))
                        .append(" (").append(d.optString("type", "")).append(")")
                    if (d.optBoolean("is_active", false)) sb.append(" · active")
                    sb.append(" · id: ").append(d.optString("id", ""))
                }
                if (arr.length() == 0) sb.append("\n(none — no Spotify device is available right now)")
                capResult(sb.toString())
            }
            Op.queue -> {
                val sb = StringBuilder()
                val cur = root.optJSONObject("currently_playing")
                sb.append("Now playing: ").append(if (cur != null) trackLine(cur) else "(nothing)")
                val q = root.optJSONArray("queue") ?: JSONArray()
                sb.append("\nUp next — ${q.length()}:")
                for (i in 0 until minOf(q.length(), MAX_ITEMS)) {
                    val o = q.optJSONObject(i) ?: continue
                    sb.append("\n").append(i + 1).append(". ").append(trackLine(o))
                }
                if (q.length() > MAX_ITEMS) sb.append("\n[… and ${q.length() - MAX_ITEMS} more — cut at $MAX_ITEMS rows]")
                capResult(sb.toString())
            }
            Op.my_playlists -> formatItems("Your Spotify playlists:", itemsOf(root) ?: JSONArray()) { playlistLine(it) }
            Op.playlist -> {
                val sb = StringBuilder("Playlist: ").append(playlistLine(root))
                val desc = root.optString("description", "")
                if (desc.isNotEmpty()) sb.append("\n").append(desc)
                val items = root.optJSONObject("tracks")?.optJSONArray("items")
                if (items != null) {
                    sb.append("\nTracks:")
                    for (i in 0 until minOf(items.length(), MAX_ITEMS)) {
                        val o = items.optJSONObject(i) ?: continue
                        sb.append("\n").append(i + 1).append(". ").append(trackLine(o))
                    }
                    if (items.length() > MAX_ITEMS) sb.append("\n[… and ${items.length() - MAX_ITEMS} more — cut at $MAX_ITEMS rows]")
                }
                capResult(sb.toString())
            }
            Op.library -> {
                val kind = args.optString("kind", "tracks")
                formatItems("Your saved $kind:", itemsOf(root) ?: JSONArray()) { o ->
                    val inner = o.optJSONObject("track") ?: o.optJSONObject("album") ?: o.optJSONObject("episode") ?: o
                    if (inner.has("artists")) trackLine(inner) else namedLine(inner)
                }
            }
            Op.library_check -> {
                val arr = try {
                    JSONArray(body)
                } catch (e: Exception) {
                    return "Spotify library_check: Spotify answered, but the response could not be read."
                }
                val ids = idsFrom(args)
                val sb = StringBuilder("Spotify library check:")
                for (i in 0 until arr.length()) {
                    val idv = ids.getOrNull(i) ?: ""
                    sb.append("\n").append(idv).append(": ").append(if (arr.optBoolean(i, false)) "saved" else "not saved")
                }
                sb.toString()
            }
            Op.recently_played -> formatItems("Recently played:", itemsOf(root) ?: JSONArray()) { trackLine(it) }
            Op.top -> {
                val kind = args.optString("kind", "artists")
                formatItems("Your top $kind:", itemsOf(root) ?: JSONArray()) { o ->
                    if (o.has("artists")) trackLine(o) else namedLine(o)
                }
            }
            Op.search -> formatItems("Spotify search results:", itemsOf(root) ?: JSONArray()) { o ->
                when {
                    o.has("artists") && o.optString("type", "") == "track" -> trackLine(o)
                    o.optString("type", "") == "playlist" -> playlistLine(o)
                    else -> namedLine(o)
                }
            }
            Op.catalogue -> {
                val sb = StringBuilder("Spotify: ").append(if (root.has("artists")) trackLine(root) else namedLine(root))
                val rel = root.optString("release_date", "")
                if (rel.isNotEmpty()) sb.append(" · released ").append(rel)
                val pop = if (root.has("popularity")) root.optInt("popularity", -1) else -1
                if (pop >= 0) sb.append(" · popularity $pop")
                val uri = root.optString("uri", "")
                if (uri.isNotEmpty()) sb.append("\n").append(uri)
                sb.toString()
            }
            Op.followed_artists -> formatItems("Artists you follow:", itemsOf(root) ?: JSONArray()) { namedLine(it) }
            Op.follow_check -> {
                val arr = try {
                    JSONArray(body)
                } catch (e: Exception) {
                    return "Spotify follow_check: Spotify answered, but the response could not be read."
                }
                val ids = idsFrom(args)
                val sb = StringBuilder("Spotify follow check:")
                for (i in 0 until arr.length()) {
                    val idv = ids.getOrNull(i) ?: ""
                    sb.append("\n").append(idv).append(": ").append(if (arr.optBoolean(i, false)) "followed" else "not followed")
                }
                sb.toString()
            }
            Op.show -> {
                val sb = StringBuilder("Spotify: ").append(namedLine(root))
                val desc = root.optString("description", "")
                if (desc.isNotEmpty()) sb.append("\n").append(desc.take(500))
                val resume = root.optJSONObject("resume_point")
                if (resume != null && resume.has("resume_position_ms")) {
                    sb.append("\nPlayback position: ").append(msToMinSec(resume.optLong("resume_position_ms", 0)))
                    if (resume.optBoolean("fully_played", false)) sb.append(" (fully played)")
                }
                capResult(sb.toString())
            }
            else -> "Spotify ${op.name}: done."
        }
    }

    /** A write result from a 2xx answer: claims only what
     *  the response names (a created playlist's id/name; the
     *  snapshot of a playlist change). Pure. */
    fun formatWriteSuccess(op: Op, args: JSONObject, code: Int, body: String): String {
        val base = when (op) {
            Op.play -> "Spotify: playback started."
            Op.pause -> "Spotify: playback paused."
            Op.next -> "Spotify: skipped to the next track."
            Op.previous -> "Spotify: skipped to the previous track."
            Op.seek -> "Spotify: seeked to ${msToMinSec(args.optInt("position_ms", 0).toLong())}."
            Op.volume -> "Spotify: volume set to ${args.optInt("volume_percent", 0)}%."
            Op.shuffle -> "Spotify: shuffle ${if (args.optString("state", "true") == "false") "off" else "on"}."
            Op.repeat -> "Spotify: repeat set to ${args.optString("state", "off")}."
            Op.transfer -> "Spotify: playback transferred."
            Op.queue_add -> "Spotify: added to the queue."
            Op.playlist_create -> "Spotify: playlist created."
            Op.playlist_edit -> "Spotify: playlist updated."
            Op.playlist_add -> "Spotify: items added to the playlist."
            Op.playlist_remove -> "Spotify: items removed from the playlist."
            Op.playlist_reorder -> "Spotify: playlist reordered."
            Op.playlist_replace -> "Spotify: playlist items replaced."
            Op.playlist_cover -> "Spotify: playlist cover updated."
            Op.playlist_follow -> "Spotify: playlist ${if (args.optBoolean("follow", true)) "followed" else "unfollowed"}."
            Op.library_modify -> if (args.optBoolean("save", true)) "Spotify: saved to your library." else "Spotify: removed from your library."
            Op.follow -> "Spotify: ${if (args.optBoolean("follow", true)) "followed" else "unfollowed"}."
            else -> "Spotify ${op.name}: done."
        }
        if (body.isBlank()) return base
        val root = try {
            JSONObject(body)
        } catch (e: Exception) {
            return base
        }
        val pid = root.optString("id", "")
        val name = root.optString("name", "")
        val snap = root.optString("snapshot_id", "")
        val sb = StringBuilder(base)
        if (op == Op.playlist_create && pid.isNotEmpty()) {
            sb.append(" \"${name}\" · id: $pid")
        } else if (snap.isNotEmpty()) {
            sb.append(" (snapshot $snap)")
        }
        return sb.toString()
    }

    // ================= transport =================

    /** Replaces the HTTP call in host fixtures:
     *  (method, url, token, body, contentType) -> (code, body). */
    @Volatile
    var transportOverride: ((method: String, url: String, token: String, body: String?, contentType: String) -> Pair<Int, String>)? = null

    /** One Spotify call. GET and POST-JSON ride the
     *  platform's ConnectorHttp; PUT / DELETE / the cover
     *  PUT ride the tree's HttpURLConnection idiom (see the
     *  file header). Worker thread only. */
    private fun call(req: Req, token: String): Pair<Int, String> {
        transportOverride?.let { return it(req.method, API_BASE + req.path, token, req.body, req.contentType) }
        if (req.method == "GET") return ConnectorHttp.get(API_BASE + req.path, token)
        if (req.method == "POST" && req.contentType == "application/json") {
            return ConnectorHttp.postJson(API_BASE + req.path, token, req.body)
        }
        val conn = URL(API_BASE + req.path).openConnection() as HttpURLConnection
        conn.requestMethod = req.method
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/json")
        if (req.body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", req.contentType)
            conn.outputStream.use { it.write(req.body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        return code to text
    }

    private fun reached(e: Exception): String =
        "Spotify could not be reached: ${e.message ?: e.javaClass.simpleName}"

    /** Gate-first helper: null on ALLOW, or the exact
     *  refusal result on any other verdict (the mail shape). */
    private fun gateOrRefusal(op: Op): String? {
        val verdict = try {
            NovaGate.awaitApproval("messages", "Spotify: ${op.label}")
        } catch (e: Exception) {
            NovaGate.Verdict.GATE_ERROR
        }
        return if (verdict == NovaGate.Verdict.ALLOW) null
        else "Spotify ${op.name} not run — ${NovaGate.refusalText(verdict, "Sending messages & email")}. Nothing was sent to Spotify."
    }

    /** LD-4: the read op (and its args) that returns the state
     *  a write op is about to change. Playback ops read the
     *  player; content writes read their object. Covers all
     *  twenty WRITE ops in the census above. */
    fun priorReadOpFor(op: Op, args: JSONObject): Pair<String, JSONObject>? = when (op.name) {
        "play", "pause", "next", "previous", "seek", "volume", "shuffle", "repeat", "transfer" ->
            "playback_state" to JSONObject()
        "queue_add" -> "queue" to JSONObject()
        "playlist_create" -> "my_playlists" to JSONObject()
        "playlist_edit", "playlist_add", "playlist_remove", "playlist_reorder",
        "playlist_replace", "playlist_cover", "playlist_follow" ->
            "playlist" to JSONObject().put("playlist_id", args.optString("playlist_id", ""))
        "library_modify" -> {
            val kind = args.optString("kind", "")
            val id = args.optString("id", "")
            if (kind.isEmpty() || id.isEmpty()) null
            else "library_check" to JSONObject().put("kind", kind).put("ids", id)
        }
        "follow" -> {
            val kind = args.optString("kind", "")
            val id = args.optString("id", "")
            if (kind.isEmpty() || id.isEmpty()) null
            else "follow_check" to JSONObject().put("kind", kind).put("ids", id)
        }
        else -> null
    }

    /** LD-4: perform the prior-state read over this tool's own
     *  transport. Null when the read could not be performed at
     *  all — the write then cannot land. */
    private fun priorReadFor(op: Op, args: JSONObject, token: String): NovaPackets.PriorRead? {
        val (readId, readArgs) = priorReadOpFor(op, args) ?: return null
        val readOp = opNamed(readId) ?: return null
        return try {
            val (code, body) = call(requestFor(readOp, readArgs), token)
            NovaPackets.PriorRead(body, code)
        } catch (e: Exception) {
            null
        }
    }

    /** LD-4: the road back where the contract's own ops hold a
     *  true inverse. */
    fun inverseFor(opId: String): String? = when (opId) {
        "pause" -> "resume playback (play)"
        "play" -> "pause playback (pause)"
        "seek" -> "seek back to the position in the packet's prior state (seek)"
        "volume" -> "set the volume back to the packet's prior state (volume)"
        "shuffle" -> "set shuffle back to the packet's prior state (shuffle)"
        "repeat" -> "set repeat back to the packet's prior state (repeat)"
        "transfer" -> "transfer playback back to the device named in the packet's prior state (transfer)"
        "playlist_add" -> "remove the added items (playlist_remove)"
        "playlist_remove" -> "add the removed items back (playlist_add)"
        "playlist_edit" -> "re-apply the prior name and details from the packet's prior state (playlist_edit)"
        "playlist_reorder" -> "reorder back to the order in the packet's prior state (playlist_reorder)"
        "playlist_replace" -> "restore the prior items from the packet's prior state (playlist_replace)"
        "playlist_follow" -> "reverse the follow state with the same call (playlist_follow)"
        "library_modify" -> "the same call with the opposite action (library_modify)"
        "follow" -> "the same call with the opposite action (follow)"
        else -> null
    }

    /** LD-4: the road back where no true inverse exists. */
    fun compensatingFor(opId: String): String? = when (opId) {
        "next", "previous" ->
            "no inverse exists — the track change cannot be undone; play the prior track named in the packet's prior state to return to it"
        "queue_add" ->
            "no remove-from-queue operation exists in her Spotify ops — the queued item plays, or the queue is left to roll off"
        "playlist_create" ->
            "no delete-playlist operation exists in her Spotify ops — the owner can delete the playlist in Spotify itself"
        "playlist_cover" ->
            "the prior cover image itself is not in her ops to restore — set a new cover (playlist_cover) or leave it; the packet's prior state records the playlist as it stood"
        else -> null
    }

    // ================= executor =================

    /** LD-2: the quarantine expectation this op's reply is
     *  examined under (NovaQuarantine). List reads are
     *  record-checked (a list item may carry its subject
     *  inside its "track" sub-object); the two positional
     *  check ops carry bare boolean arrays — no records, so
     *  record-checking is off; writes are parse-checked only. */
    private fun specFor(op: Op): NovaQuarantine.Spec {
        val subjects = listOf("id", "uri", "name")
        return when (op) {
            Op.library_check, Op.follow_check ->
                NovaQuarantine.Spec(NovaQuarantine.Expect.ANY, recordCheck = false)
            Op.my_playlists, Op.library, Op.recently_played, Op.top, Op.followed_artists ->
                NovaQuarantine.Spec(
                    NovaQuarantine.Expect.RECORDS,
                    wrapperKeys = listOf("items", "artists"),
                    subjectKeys = subjects, recordUnwrapKeys = listOf("track", "album", "episode", "show")
                )
            Op.devices ->
                NovaQuarantine.Spec(
                    NovaQuarantine.Expect.RECORDS,
                    wrapperKeys = listOf("devices"), subjectKeys = subjects
                )
            Op.queue ->
                NovaQuarantine.Spec(
                    NovaQuarantine.Expect.RECORDS,
                    wrapperKeys = listOf("queue"),
                    subjectKeys = subjects, recordUnwrapKeys = listOf("track", "album", "episode", "show")
                )
            Op.search ->
                NovaQuarantine.Spec(
                    NovaQuarantine.Expect.RECORDS,
                    wrapperKeys = listOf("tracks", "albums", "artists", "playlists", "episodes", "shows"),
                    subjectKeys = subjects, recordUnwrapKeys = listOf("track", "album", "episode", "show")
                )
            Op.profile, Op.playback_state, Op.currently_playing, Op.playlist, Op.catalogue, Op.show ->
                NovaQuarantine.Spec(NovaQuarantine.Expect.STATE)
            else -> NovaQuarantine.Spec(NovaQuarantine.Expect.ANY)
        }
    }

    fun runSpotifyTool(args: JSONObject): String {
        val opName = args.optString("operation", "")
        val op = opNamed(opName)
            ?: return "Unknown spotify operation \"$opName\" — use one of: ${OPS.joinToString(", ") { it.name }}."
        // The truth rule, tool-side: not CONNECTED → the
        // platform refusal, before anything else, zero network.
        if (NovaSettingsSpotify.doorState() != "CONNECTED") {
            return NovaConnectorTools.notConnectedRefusal(NovaSettingsSpotify.SLOT)
        }
        missingArgRefusal(op, args)?.let { return it }
        // Gate pins: content writes ask BEFORE any HTTP;
        // playback ops and reads never reach the gate.
        capFor(op)?.let { gateOrRefusal(op)?.let { r -> return r } }
        val rec = try {
            NovaConnectorDoor.liveRecord(NovaSettingsSpotify.SLOT) { old -> NovaSettingsSpotify.refreshRecord(old) }
        } catch (e: Exception) {
            null
        } ?: return "Spotify ${op.name} not run — the saved sign-in has expired and could not be refreshed. Reconnect Spotify from its door, then ask again."
        // LD-4: the prior-state packet — after the gate, the
        // state this write is about to change is read back over
        // this tool's own transport and filed under the call's
        // packet before the write fires. No prior-state read,
        // no write.
        var packetGuard: NovaPackets.Guard? = null
        if (op.kind == Kind.WRITE && priorReadOpFor(op, args) != null) {
            val begin = NovaPackets.beginConnectorWrite(
                NovaPackets.loadedStoreDir(), "spotify", op.name, "Spotify: ${op.label}",
                priorReadFor(op, args, rec.at), inverseFor(op.name), compensatingFor(op.name)
            )
            if (begin is NovaPackets.Begin.Failed) {
                return "Spotify ${op.name} not run — the prior state could not be read and filed first, so the change did not land."
            }
            packetGuard = (begin as? NovaPackets.Begin.Ready)?.guard
            if (packetGuard != null && !NovaPackets.writeAllowed(packetGuard)) {
                NovaPackets.settleConnectorWrite(packetGuard, fired = false, ok = false, resultText = null)
                return "Spotify ${op.name} not run — the prior-state packet could not be verified, so the change did not land."
            }
        }
        val req = requestFor(op, args)
        val (code, body) = try {
            call(req, rec.at)
        } catch (e: Exception) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return "Spotify ${op.name} failed — ${reached(e)}."
        }
        if (code == 401) {
            // The token was rejected: re-verify the door ONCE
            // and report that outcome — never retry blind.
            val v = try {
                NovaSettingsSpotify.verifyBlocking()
            } catch (e: Exception) {
                NovaSettingsSpotify.VerifyResult(false, "", reached(e))
            }
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return if (v.ok) {
                "Spotify ${op.name} not run — Spotify rejected the saved sign-in (HTTP 401), but re-checking the connection just now verified it as ${v.identity}. Ask again and Nova will retry with the fresh sign-in."
            } else {
                "Spotify ${op.name} not run — Spotify rejected the saved sign-in (HTTP 401), and re-checking the connection failed: ${v.reason} Reconnect Spotify from its door, then ask again."
            }
        }
        if (code !in 200..299) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return "Spotify ${op.name} failed — ${spotifyError(op, code, body)}"
        }
        // LD-2: the 2xx body is examined at the quarantine
        // seam before any formatter believes it; the formatter
        // receives the CLEANED body.
        val clean = try {
            NovaQuarantine.inspectLive(
                "spotify", "spotify/${op.name}", "Spotify ${op.name} failed", "Spotify",
                body, specFor(op)
            )
        } catch (r: NovaQuarantine.Refusal) {
            if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = false, resultText = null)
            return r.line
        }
        val out = if (op.kind == Kind.READ) formatRead(op, args, clean) else formatWriteSuccess(op, args, code, clean)
        if (packetGuard != null) NovaPackets.settleConnectorWrite(packetGuard, fired = true, ok = true, resultText = out)
        return out
    }
}
