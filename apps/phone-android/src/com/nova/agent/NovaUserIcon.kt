package com.nova.agent

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * NovaUserIcon — HIS icon (Appearance build, owner order
 * 2026-11-24 13:41 EST: "I want to be able to add my own
 * photo as an icon for the user message… it needs to be
 * inside the appearance tab").
 *
 * ONE icon, ONE source of truth: the signed-in account's
 * record in the NovaAccounts registry. The record carries
 * the colour pick (`avatarColor`, the account-creation
 * row's eight colours) and, when he has set one, the photo
 * (`avatarPhoto` — the file name of the copied photo, ""
 * when none). Every surface that shows him reads the same
 * record through here:
 *
 *  - his messages in the chat (NovaMainActivity.messageView),
 *  - the account tiles (NovaLogin's picker rows,
 *    NovaScreens.profileAvatar),
 *  - the Settings › Appearance "Your icon" seat itself.
 *
 * The photo itself is COPIED into his account's own store
 * directory (filesDir/nova_store/accounts/<id>/user-icon.jpg,
 * beside his account store file) at pick time — a hand-off
 * at his direction, named to him on the surface — so the
 * icon survives the original photo moving or being deleted.
 * It is centre-cropped square and scaled to [ICON_PX] at
 * copy time; the circle is a render-time mask.
 *
 * Remove-photo is one door: the copied file is deleted and
 * the record field cleared — nothing of the photo is kept
 * afterwards beyond the removal's own journal line.
 *
 * The pure half (file placement, crop math, which icon a
 * record wears) is [NovaUserIconLogic] — no Android graphics
 * — so the host fixture drives it directly.
 */
object NovaUserIconLogic {

    /** The copied photo's file name inside his account dir. */
    const val ICON_NAME: String = "user-icon.jpg"

    /** The copied photo's edge, px (square). */
    const val ICON_PX: Int = 256

    /** His account's directory — the same directory
     *  NovaStore.accountFile puts his store file in, with
     *  the same id sanitising. */
    fun accountDir(filesDir: File, accountId: String): File {
        val safe = accountId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return File(File(File(filesDir, NovaStore.STORE_DIR), "accounts"), safe)
    }

    fun iconFile(filesDir: File, accountId: String): File =
        File(accountDir(filesDir, accountId), ICON_NAME)

    /** The record's photo field ("" / absent = no photo). */
    fun photoName(acct: JSONObject): String = acct.optString("avatarPhoto", "")

    /** A photo stands only when the record names it AND the
     *  copied file is actually there — a record pointing at a
     *  vanished file falls back to letter + colour, honestly,
     *  never a blank circle. */
    fun hasPhoto(filesDir: File, acct: JSONObject): Boolean =
        photoName(acct) == ICON_NAME && iconFile(filesDir, acct.optString("id", "")).isFile

    enum class Kind { PHOTO, LETTER }

    /** Which icon a record wears right now. */
    fun kindOf(filesDir: File, acct: JSONObject): Kind =
        if (hasPhoto(filesDir, acct)) Kind.PHOTO else Kind.LETTER

    /** Centre-crop square for a [w] x [h] source:
     *  [left, top, side]. Pure. A degenerate source (any
     *  dimension <= 0) yields [0, 0, 0] and the caller
     *  refuses it. */
    fun centerCrop(w: Int, h: Int): IntArray {
        if (w <= 0 || h <= 0) return intArrayOf(0, 0, 0)
        val side = minOf(w, h)
        return intArrayOf((w - side) / 2, (h - side) / 2, side)
    }

    // ---------- His colour, worn by his messages ----------
    // CLARIFICATION OF RECORD (owner, 2026-11-24 13:46 EST:
    // "the different colors I can choose for my messages,
    // it doesn't work"): the pick was stored on the account
    // record and read ONLY by the avatar tiles — the chat
    // face never read it, so his messages never wore his
    // colour. The wire is: account record → messageView →
    // NovaUi.bubbleMe(fill) + the ink below. One stored
    // value; creation pick, Appearance pick, account tile,
    // message icon and message bubble all read it.

    /** The two candidate inks on a coloured bubble: white
     *  and pure black — the values live in NovaTheme
     *  (iconInkLight / iconInkDark, the token source; the
     *  dark candidate's measure over the palette is
     *  recorded there: #171B22 topped out at 4.16:1 on
     *  the amber pick, black reads 5.06:1 and changes no
     *  other pick's chosen ink). */
    /** The opening face's greeting (owner refinement
     *  2026-11-24 14:03 EST, the Gemini reference): she
     *  greets him BY the name on his account — the name he
     *  put in at the beginning. The name is read from the
     *  account record by the caller and passed in; an empty
     *  name gives the plain greeting, never a guessed one. */
    fun greetingFor(accountName: String): String {
        val n = accountName.trim()
        val part = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
            in 0..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
        return if (n.isNotEmpty()) "$part, $n — what can I help with?" else "$part — what can I help with?"
    }

    val INK_LIGHT: Int get() = NovaTheme.iconInkLight
    val INK_DARK: Int get() = NovaTheme.iconInkDark

    /** WCAG relative luminance of an ARGB colour. Pure. */
    fun luminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = lin((argb shr 16) and 0xFF)
        val g = lin((argb shr 8) and 0xFF)
        val b = lin(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** WCAG contrast ratio between two ARGB colours. Pure. */
    fun contrastRatio(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** The ink his words wear on a bubble of colour [bg]:
     *  whichever of the two candidate inks reads better on
     *  it. Deterministic — the same colour always picks the
     *  same ink, in both theme modes (the bubble colour is
     *  his pick, not a mode token). */
    fun inkOn(bg: Int): Int =
        if (contrastRatio(INK_LIGHT, bg) >= contrastRatio(INK_DARK, bg)) INK_LIGHT else INK_DARK
}

object NovaUserIcon {

    // One-entry render cache: there is one user icon per
    // account; keyed by the file's path + stamp so a re-pick
    // or removal is never served stale.
    private var cacheKey: String = ""
    private var cacheBmp: Bitmap? = null

    /** Copy [src] in as his icon: centre-crop square, scale
     *  to the icon edge, JPEG into his account directory
     *  (temp file + rename, so a failed copy never leaves a
     *  torn icon), and name the file on his record. The
     *  caller (NovaAccounts) persists the registry and
     *  journals. False = nothing changed. */
    fun applyPhoto(filesDir: File, acct: JSONObject, src: Bitmap): Boolean {
        val crop = NovaUserIconLogic.centerCrop(src.width, src.height)
        if (crop[2] <= 0) return false
        return try {
            val squared = Bitmap.createBitmap(src, crop[0], crop[1], crop[2], crop[2])
            val scaled = if (squared.width == NovaUserIconLogic.ICON_PX) squared
                else Bitmap.createScaledBitmap(squared, NovaUserIconLogic.ICON_PX, NovaUserIconLogic.ICON_PX, true)
            val dir = NovaUserIconLogic.accountDir(filesDir, acct.optString("id", ""))
            dir.mkdirs()
            val tmp = File(dir, NovaUserIconLogic.ICON_NAME + ".tmp")
            FileOutputStream(tmp).use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)) return false
            }
            val dest = NovaUserIconLogic.iconFile(filesDir, acct.optString("id", ""))
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            acct.put("avatarPhoto", NovaUserIconLogic.ICON_NAME)
            cacheKey = ""
            cacheBmp = null
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The remove door: the copied file is deleted and the
     *  record field cleared. False when there was no photo
     *  to remove. The caller persists + journals. */
    fun removePhoto(filesDir: File, acct: JSONObject): Boolean {
        if (NovaUserIconLogic.photoName(acct).isEmpty()) return false
        try {
            NovaUserIconLogic.iconFile(filesDir, acct.optString("id", "")).delete()
        } catch (e: Exception) {
        }
        acct.put("avatarPhoto", "")
        cacheKey = ""
        cacheBmp = null
        return true
    }

    /** The copied photo decoded + circle-masked, or null
     *  when he wears letter + colour. */
    fun photoBitmap(filesDir: File, acct: JSONObject): Bitmap? {
        if (!NovaUserIconLogic.hasPhoto(filesDir, acct)) return null
        val f = NovaUserIconLogic.iconFile(filesDir, acct.optString("id", ""))
        val key = f.absolutePath + "@" + f.lastModified() + ":" + f.length()
        if (key == cacheKey) return cacheBmp
        val raw = try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (e: Exception) {
            null
        } ?: return null
        val circ = circleBitmap(raw)
        cacheKey = key
        cacheBmp = circ
        return circ
    }

    /** [src] masked to its inscribed circle. */
    fun circleBitmap(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        if (size <= 0) return src
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return out
    }

    /** The photo as a round ImageView at [sizeDp], or null
     *  when he wears letter + colour (the caller then draws
     *  its standing letter form). */
    fun photoViewOrNull(act: Activity, acct: JSONObject, sizeDp: Int): ImageView? {
        val bmp = photoBitmap(act.filesDir, acct) ?: return null
        val iv = ImageView(act)
        iv.setImageBitmap(bmp)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return iv
    }

    /** His icon at [sizeDp]: the photo when he set one,
     *  else his initial on his colour — the in-app face form
     *  (NovaScreens.profileAvatar's letter rendering). */
    fun iconView(act: Activity, acct: JSONObject, sizeDp: Int): View {
        photoViewOrNull(act, acct, sizeDp)?.let { return it }
        val tv = NovaUi.text(
            act, NovaLoginLogic.initialOf(acct.optString("name", "")),
            if (sizeDp >= 52) 22f else 15f,
            NovaLoginLogic.glyphInk(NovaLoginLogic.avatarColorOf(acct), NovaTheme.onPrimary()), bold = true
        )
        tv.gravity = Gravity.CENTER
        tv.background = NovaUi.circle(act, NovaLoginLogic.avatarColorOf(acct))
        tv.layoutParams = LinearLayout.LayoutParams(NovaUi.dp(act, sizeDp), NovaUi.dp(act, sizeDp))
        return tv
    }
}
