package br.com.iaparahistorias

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.*
import kotlin.random.Random

/** Fundo decorativo estático. Inserir atrás do conteúdo, em um FrameLayout. */
class LibraVelleCosmosView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gold = 0xFFFFD590.toInt()
    private val ivory = 0xFFF6EBD2.toInt()
    private val density = resources.displayMetrics.density
    private data class Star(val x: Float, val y: Float, val r: Float, val alpha: Float, val gold: Boolean)
    private val stars = Random(7).let { rng -> List(260) { i ->
        Star(rng.nextFloat(), rng.nextFloat(), .35f + rng.nextFloat() * .8f,
            .18f + rng.nextFloat() * .62f, i % 4 == 0)
    } }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; isClickable = false; isFocusable = false }
    private fun dp(v: Float) = v * density
    private fun tint(color: Int, alpha: Float) = (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f)*255).roundToInt() shl 24)
    private fun solid(color: Int, stroke: Float = 0f) {
        paint.shader = null; paint.color = color
        paint.style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke; paint.strokeCap = Paint.Cap.ROUND
    }
    private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        solid(Color.WHITE)
        paint.shader = RadialGradient(x, y, r, intArrayOf(color, tint(color, 0f)), null, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint); paint.shader = null
    }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat(); val s = min(w,h)
        if (s <= 0f) return
        solid(Color.WHITE)
        paint.shader = LinearGradient(0f,0f,0f,h, intArrayOf(0xFF10091F.toInt(),0xFF211035.toInt(),0xFF0D0820.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f,0f,w,h,paint); paint.shader = null
        glow(c,w*.94f,h*.18f,s*.75f,0x558A3FB8)
        glow(c,w*.05f,h*.43f,s*.72f,0x45404FB5)
        glow(c,w*.96f,h*.67f,s*.65f,0x559A488E)
        glow(c,w*.12f,h*.95f,s*.70f,0x447A3FC0)
        glow(c,w*.5f,h*.10f,s*.55f,0x304A1D6E)
        ring(c,w*.96f,h*.05f,s*.43f)
        ring(c,w*.04f,h*.51f,s*.49f)
        ring(c,w*.10f,h*.99f,s*.35f)
        for (offset in listOf(.22f,.69f)) {
            val y=h*offset
            val path=Path().apply {
                moveTo(-s*.12f,y+s*.40f)
                cubicTo(w*.20f,y-s*.20f,w*.72f,y+s*.38f,w+s*.10f,y-s*.30f)
            }
            for ((thickness,alpha) in listOf(22f to .018f,10f to .035f,3f to .07f, .7f to .16f)) {
                solid(tint(gold,alpha),dp(thickness)); c.drawPath(path,paint)
            }
        }
        for (star in stars) {
            solid(tint(if(star.gold) gold else ivory,star.alpha))
            c.drawCircle(star.x*w,star.y*h,dp(star.r),paint)
        }
        constellation(c,w,h,listOf(.04f to .16f,.12f to .11f,.19f to .055f,.28f to .06f))
        constellation(c,w,h,listOf(.75f to .045f,.88f to .075f,.95f to .15f))
        for ((x,y) in listOf(.08f to .20f,.92f to .36f,.06f to .67f,.88f to .90f)) sparkle(c,w*x,h*y,dp(4f))
    }
    private fun ring(c: Canvas,x:Float,y:Float,r:Float) {
        solid(tint(gold,.14f),dp(.65f))
        for (ratio in listOf(1f,.86f,.60f)) c.drawCircle(x,y,r*ratio,paint)
        for(i in 0 until 12) {
            val a=(i*30.0+15.0)*PI/180.0
            val dx=cos(a).toFloat(); val dy=sin(a).toFloat()
            c.drawLine(x+dx*r*.60f,y+dy*r*.60f,x+dx*r,y+dy*r,paint)
        }
    }
    private fun constellation(c:Canvas,w:Float,h:Float,points:List<Pair<Float,Float>>) {
        solid(tint(gold,.30f),dp(.7f))
        for(i in 1 until points.size) {
            val (ax,ay)=points[i-1]; val (bx,by)=points[i]
            c.drawLine(ax*w,ay*h,bx*w,by*h,paint)
        }
        for ((x,y) in points) sparkle(c,x*w,y*h,dp(3f))
    }
    private fun sparkle(c:Canvas,x:Float,y:Float,r:Float) {
        glow(c,x,y,r*3,tint(gold,.28f))
        solid(tint(ivory,.88f))
        val p=Path().apply {
            moveTo(x,y-r*1.5f); quadTo(x,y,x+r,y); quadTo(x,y,x,y+r*1.5f)
            quadTo(x,y,x-r,y); quadTo(x,y,x,y-r*1.5f); close()
        }
        c.drawPath(p,paint)
    }
}
