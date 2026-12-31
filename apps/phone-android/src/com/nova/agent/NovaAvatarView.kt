package com.nova.agent

import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.widget.ImageView
import java.nio.ByteOrder
import kotlin.math.sqrt

// A per-utterance envelope. Decode the existing rendered file only; never
// capture system audio. A failed decoder must not interrupt the speaker.
internal class NovaMouth {
    private val levels = FloatArray(18001)
    @Volatile var opening = 0f
    @Volatile private var stopped = false
    fun begin(path: String) {
        active = this
        Thread({
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(path)
                val fmt = extractor.getTrackFormat(0)
                extractor.selectTrack(0)
                val decoder = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
                codec = decoder
                decoder.configure(fmt,null,null,0)
                decoder.start()
                var end = false
                var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val info = MediaCodec.BufferInfo()
                while (!stopped && active === this) {
                    if (!end) {
                        val id = decoder.dequeueInputBuffer(2000L)
                        if (id >= 0) {
                            val n = extractor.readSampleData(decoder.getInputBuffer(id)!!,0)
                            end = n < 0
                            decoder.queueInputBuffer(id,0,n.coerceAtLeast(0),if(end) 0L else extractor.sampleTime,
                                if(end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            if(!end) extractor.advance()
                        }
                    }
                    val id = decoder.dequeueOutputBuffer(info,3000L)
                    if(id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if(id < 0) continue
                    if(info.size > 0) {
                        val data = decoder.getOutputBuffer(id)!!.order(ByteOrder.LITTLE_ENDIAN)
                        data.position(info.offset)
                        data.limit(info.offset+info.size)
                        val pcm = data.asShortBuffer()
                        val count = (rate*channels/100).coerceAtLeast(1)
                        var slot = (info.presentationTimeUs/10000).toInt()
                        while(pcm.hasRemaining()) {
                            val n = minOf(count,pcm.remaining())
                            var sum = 0.0
                            repeat(n) { val x=pcm.get().toDouble(); sum+=x*x }
                            if(slot in levels.indices) levels[slot] = NovaAvatarMode.level(sqrt(sum/n))
                            slot++
                        }
                        ready = true
                    }
                    decoder.releaseOutputBuffer(id,false)
                    if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            } catch (_: Exception) {
                // Closed mouth on unavailable decoder.
            } finally {
                runCatching { codec?.release() }
                extractor.release()
            }
        }, "NovaSpeechEnvelope").start()
    }
    @Volatile private var ready = false
    fun sample(ms:Int) {
        opening = if(!ready || stopped) 0f else NovaAvatarMode.atPlayback(levels,ms)
    }
    fun close() {
        stopped=true
        opening=0f
        if(active===this) active=null
    }
    companion object { @Volatile var active:NovaMouth?=null }
}

@Suppress("DEPRECATION")
internal class NovaAvatarView(context:Context): ImageView(context) {
    private val face by lazy { runCatching { context.assets.open("avatar-chat.png").use { BitmapFactory.decodeStream(it) } }.getOrNull() }
    private class Clip(bytes:ByteArray) {
        val movie = runCatching { Movie.decodeByteArray(bytes,0,bytes.size) }.getOrNull()
            ?.takeIf { it.width()>0 && it.height()>0 && it.duration()>0 }
        val still = if(movie==null) BitmapFactory.decodeByteArray(bytes,0,bytes.size) else null
    }
    private fun movie(asset:String) = runCatching {
        context.assets.open(asset).use { Clip(it.readBytes()) }
    }.getOrNull()
    private val thinking by lazy { movie("avatar-thinking.gif") }
    private val paint by lazy { movie("avatar-paint.gif") }
    private val work by lazy { movie("avatar-work.gif") }
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path=Path()
    private val src=Rect(0,0,416,416)
    private val dst=RectF()
    private val poses=arrayOf("chat","thinking","work","paint")
    private val weights=floatArrayOf(1f,0f,0f,0f)
    private val start=weights.copyOf()
    private var target=0
    private var changedAt=0L
    private val edge=Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var maskSize=0f
    private val blend=Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.ADD) }
    init { setLayerType(LAYER_TYPE_SOFTWARE,null) }

    fun update(next:String) {
        val index=poses.indexOf(next).coerceAtLeast(0)
        if(target==index) {
            if(index==0 && NovaMouth.active!=null) invalidate()
            return
        }
        weights.copyInto(start)
        target=index
        changedAt=if(android.os.Build.VERSION.SDK_INT>=26 && !android.animation.ValueAnimator.areAnimatorsEnabled())
            0L else SystemClock.uptimeMillis()
        contentDescription=when(next) {
            "thinking" -> "Nova thinking — open cabinet"
            "paint" -> "Nova painting — open cabinet"
            "work" -> "Nova working — open cabinet"
            "chat" -> "Nova chatting — open cabinet"
            else -> "Nova — her cabinet"
        }
        invalidate()
    }
    // Eye positions in a 200-unit portrait. Render last so blinking and speech remain visible.
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private fun glasses(c: Canvas, state: String, size: Float) {
        val save = c.save()
        c.scale(size / 200f, size / 200f)
        when (state) {
            "chat" -> { c.translate(98f, 87f); c.rotate(-6f) }
            "thinking" -> { c.translate(95f, 84f); c.rotate(-16f) }
            "work" -> { c.translate(87f, 83f); c.rotate(-19f); c.scale(.83f,.9f) }
            "paint" -> { c.translate(118f, 83f); c.rotate(-14f); c.scale(.84f,.91f) }
            else -> { c.restoreToCount(save); return }
        }
        rim.color = 0xff20152e.toInt()
        rim.strokeWidth = 3.4f
        c.drawLine(-40f,-5f,-46f,-8f,rim)
        c.drawLine(40f,-5f,if(state=="work" || state=="paint") 58f else 46f,-10f,rim)
        c.drawArc(-6f,-4f,6f,6f,195f,150f,false,rim)
        for (side in -1..1 step 2) {
            val x = side * 22f
            rim.color = 0xff20152e.toInt()
            rim.strokeWidth = 3.4f
            c.drawRoundRect(x-17.5f,-12f,x+17.5f,14f,12f,12f,rim)
            rim.color = if (side < 0) 0xff83dded.toInt() else 0xffd4afff.toInt()
            rim.strokeWidth = 1.1f
            c.drawLine(x-10f,-12f,x+7f,-12f,rim)
            c.drawLine(x-12f,-5f,x-9f,-8f,rim)
        }
        c.restoreToCount(save)
    }
    private var expansion = 0f
    private var resize: android.animation.ValueAnimator? = null
    var activityVisible = false
        set(value) {
            if (field == value) return
            field = value
            resize?.cancel()
            resize = android.animation.ValueAnimator.ofFloat(expansion, if (value) 1f else 0f).apply {
                duration = 220L
                addUpdateListener {
                    expansion = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            invalidate()
        }

    // Draw in the existing footer so activity changes never shift the portrait.
    private val letters = Path().apply {
        moveTo(2f, 21f); lineTo(2f, 4f); lineTo(32f, 20f); lineTo(32f, 3f)
        addRoundRect(44f, 4f, 76f, 20f, 6f, 6f, Path.Direction.CW)
        moveTo(87f, 3f); lineTo(102f, 20f); lineTo(106f, 20f); lineTo(121f, 3f)
        moveTo(128f, 21f); lineTo(144f, 3f); lineTo(160f, 21f)
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.6f
        strokeJoin = Paint.Join.ROUND
        shader = LinearGradient(0f, 1f, 0f, 24f,
            intArrayOf(0xffc4c6ff.toInt(), Color.WHITE, 0xff888cff.toInt()),
            null, Shader.TileMode.CLAMP)
    }
    private val spark = Path().apply {
        moveTo(139f, 22f); lineTo(144f, 15f); lineTo(149f, 22f); close()
    }
    private val cyan = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff36dcff.toInt() }

    private fun drawWordmark(c: Canvas) {
        if (activityVisible || expansion > 0f || paddingBottom <= 0) return
        val scale = minOf(width * .94f / 162f, paddingBottom * .85f / 24f)
        val checkpoint = c.save()
        c.translate(width / 2f - 81f * scale, height - paddingBottom / 2f - 12f * scale)
        c.scale(scale, scale)
        c.drawPath(letters, ink)
        c.drawPath(spark, cyan)
        c.restoreToCount(checkpoint)
    }

    override fun onDraw(c:Canvas) {
        drawWordmark(c)
        val size=minOf(width-paddingLeft-paddingRight,height-paddingTop-paddingBottom).toFloat() + minOf(paddingBottom, (width-paddingLeft-paddingRight-height+paddingTop+paddingBottom).coerceAtLeast(0))*expansion
        if(size<=0f) return
        if(size!=maskSize) {
            maskSize=size
            // Fade to transparent before the baked neon rim of the source portraits.
            edge.shader=RadialGradient(size/2,size/2,size*.475f,
                intArrayOf(Color.BLACK,Color.BLACK,Color.TRANSPARENT),
                floatArrayOf(0f,.76f,1f),Shader.TileMode.CLAMP)
        }
        val t=if(changedAt==0L) 1f else ((SystemClock.uptimeMillis()-changedAt)/260f).coerceIn(0f,1f)
        val eased=t*t*(3f-2f*t)
        val save=c.save()
        c.translate((width-size)/2,paddingTop.toFloat())
        val group=c.saveLayer(0f,0f,size,size,null)
        for(i in poses.indices) {
            val weight=start[i]*(1f-eased)+if(i==target) eased else 0f
            weights[i]=weight
            if(weight<=0f) continue
            if(weight>=1f) drawPose(c,poses[i],size)
            else {
                // Add weighted premultiplied layers so rapid changes never flash dark.
                blend.alpha=(weight*255f+.5f).toInt()
                val layer=c.saveLayer(0f,0f,size,size,blend)
                drawPose(c,poses[i],size)
                c.restoreToCount(layer)
            }
        }
        c.drawRect(0f,0f,size,size,edge)
        c.restoreToCount(group)
        c.restoreToCount(save)
        if(t<1f) postInvalidateOnAnimation()
    }

    private fun drawPose(c:Canvas,state:String,size:Float) {
        val speech=NovaMouth.active
        val art=when(state) { "paint"->paint; "work"->work; "thinking"->thinking; else->null }
        val clip=art?.movie
        val head=if(clip==null) art?.still ?: face else null
        if(clip==null && head==null) { super.onDraw(c);return }
        val portrait=c.save()
        if(clip!=null) {
            c.scale(size/clip.width(),size/clip.height())
            clip.setTime((SystemClock.uptimeMillis()%clip.duration().coerceAtLeast(1)).toInt())
            clip.draw(c,0f,0f)
            // Keep typing during spoken narration. The working portrait is angled.
            if(state=="work" && speech!=null && speech.opening>0.04f) {
                val lift=13f*speech.opening
                val save=c.save()
                c.translate(208f,239f)
                c.rotate(-16f)
                path.reset()
                path.moveTo(-21f,-1f)
                path.quadTo(0f,2f,21f,-1f)
                path.quadTo(0f,2f+lift*1.8f,-21f,-1f)
                path.close()
                brush.color=0xff481824.toInt()
                c.drawPath(path,brush)
                if(lift>4f) {
                    c.clipPath(path)
                    brush.color=0xffedcaba.toInt()
                    c.drawRect(-16f,0f,16f,3f,brush)
                }
                c.restoreToCount(save)
            }
        } else if(head!=null) {
            c.scale(size/416f,size/416f)
            c.drawBitmap(head,0f,0f,brush)
            val gap=if(state=="chat") (speech?.opening ?: 0f)*16f else 0f
            if(gap>0.6f) {
                // Move the original lower lip down, tapering at both corners.
                for(x in -31..31) {
                    val u=x/32f
                    val y=(266f-.082f*x-.005f*x*x).toInt()
                    val h=gap*(1-u*u)*(1-u*u)
                    val px=215+x
                    src.set(px,y,px+1,y+48)
                    dst.set(px.toFloat(),y+h,px+1f,y+48f)
                    c.drawBitmap(head,src,dst,brush)
                    brush.color=0xff451623.toInt()
                    c.drawRect(px.toFloat(),y.toFloat(),px+1f,y+h,brush)
                    if(h>4f) {
                        brush.color=0xffedcaba.toInt()
                        c.drawRect(px.toFloat(),y.toFloat(),px+1f,y+h*.23f,brush)
                    }
                }
            }
        }
        c.restoreToCount(portrait)
        glasses(c,state,size)
        if(isShown && windowVisibility==VISIBLE && (clip!=null || speech!=null))
            postInvalidateDelayed(if(speech!=null) 32L else 85L)
    }
}
