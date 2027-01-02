package br.com.iaparahistorias

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import androidx.core.graphics.withSave
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import kotlin.math.roundToInt

/** Coordinates in the artwork, excluding the Android system bars. */
internal class StoryHomeView(
    context: Context,
    selected: String,
    onSelect: (String) -> Unit,
    onSettings: () -> Unit,
    onProfile: () -> Unit,
    onCreate: () -> Unit
) : FrameLayout(context) {
    private val art = BitmapFactory.decodeResource(resources, R.drawable.story_home_art)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val positions = linkedMapOf<View, Rect>()
    private val modeButtons = mutableListOf<ImageButton>()
    private val cardArea = Rect(45, 1069, 807, 1259)
    private val header = Rect(0, TOP, WIDTH, 186)
    private val hero = Rect(0, 186, WIDTH, 765)
    private val backdrop = Rect(0, 765, WIDTH, 1000)
    private val inactive = Rect(308, 766, 544, 971)
    private val modeLeft = listOf(45, 308, 569)
    private val caption = Rect(0, 1000, WIDTH, 1069)
    private val footer = Rect(0, 1259, WIDTH, BOTTOM)
    private val emptySpace = Rect(0, 1259, WIDTH, 1292)
    private val coverArea = Rect(73, 1090, 246, 1237)
    private val defaultCover = crop(coverArea)
    private val star = BitmapDrawable(resources, crop(Rect(151, 0, 697, TOP)))
    private val track = Rect(279, 1205, 776, 1224)
    private val staticArt = listOf(header, hero, backdrop, footer)
    private val card = button(cardArea, "Continue sua aventura") {}
    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable()
        clipToOutline = true
        place(this, coverArea)
    }
    private val title = label(Rect(279, 1098, 779, 1150), 36f, 0xfffaf7ff.toInt())
    private val info = label(Rect(279, 1150, 779, 1191), 28f, 0xffffd280.toInt())
    private var progress = 0

    init {
        setWillNotDraw(false)
        button(Rect(635, 78, 738, 180), "Configurações do aplicativo", onSettings)
        button(Rect(738, 78, 840, 180), "Perfil", onProfile)
        modes.forEachIndexed { index, name ->
            val left = modeLeft[index]
            val mode = button(Rect(left, 766, left + 236, 971), name) {
                select(name)
                onSelect(name)
            }
            modeButtons.add(mode)
        }
        select(selected)
        button(Rect(45, 1293, 807, 1398), "Criar no Estúdio", onCreate)
        showStory(null)
    }

    private fun place(view: View, region: Rect) {
        positions[view] = region
        addView(view)
    }

    private fun button(region: Rect, name: String, action: () -> Unit) =
        ImageButton(context).apply {
            background = null
            contentDescription = name
            setOnClickListener { action() }
            place(this, region)
        }

    private fun label(region: Rect, size: Float, color: Int) = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setTypeface(Typeface.SANS_SERIF, Typeface.BOLD)
        setTextColor(color)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        tag = size
        place(this, region)
    }

    private fun select(name: String) {
        modeButtons.forEachIndexed { index, view -> view.isSelected = modes[index] == name }
        invalidate()
    }

    fun showStory(book: Book?, open: () -> Unit = {}) {
        listOf(card, cover, title, info).forEach { it.isVisible = book != null }
        if (book != null) {
            card.setOnClickListener { open() }
            title.text = book.title
            cover.setImageBitmap(defaultCover)
            updateProgress(book.mode, 0)
        }
        invalidate()
    }

    fun setCover(bitmap: Bitmap?) {
        if (bitmap != null) cover.setImageBitmap(bitmap)
    }

    fun updateProgress(description: String, percent: Int) {
        info.text = description
        progress = percent.coerceIn(0, 100)
        card.contentDescription = "Continue sua aventura. ${title.text}. $description. $progress%"
        invalidate()
    }

    private fun crop(area: Rect) = Bitmap.createBitmap(art, area.left, area.top, area.width(), area.height())

    // Only the decoration between the system clock and the system icons.
    fun windowBackground(inset: Int): LayerDrawable {
        return LayerDrawable(arrayOf(ColorDrawable(0xff07041b.toInt()), star)).apply {
            setLayerGravity(1, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            setLayerSize(1, resources.displayMetrics.widthPixels * 546 / WIDTH, inset)
        }
    }

    val navigation = BitmapDrawable(resources, crop(Rect(0, BOTTOM, WIDTH, 1834)))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // Let fillViewport fit the artwork between the system bars and the navigation.
        // On short screens the scroll view keeps the controls reachable.
        val minimumHeight = w * (BOTTOM - TOP) * 9 / (WIDTH * 10)
        val h = resolveSize(minimumHeight, heightMeasureSpec)
        setMeasuredDimension(w, h)
        (cover.background as GradientDrawable).cornerRadius = 20f * w / WIDTH
        for ((view, area) in positions) {
            val childWidth = area.width() * w / WIDTH
            val childHeight = area.height() * h / (BOTTOM - TOP)
            if (view is TextView) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, (view.tag as Float) * w / WIDTH)
            }
            view.measure(MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for ((view, area) in positions) {
            val x = (area.left * width.toFloat() / WIDTH).roundToInt()
            val y = ((area.top - TOP) * height.toFloat() / (BOTTOM - TOP)).roundToInt()
            view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) = canvas.withSave {
        canvas.scale(width.toFloat() / WIDTH, height.toFloat() / (BOTTOM - TOP))
        canvas.translate(0f, -TOP.toFloat())
        for (region in staticArt) {
            canvas.drawBitmap(art, region, region, paint)
        }
        drawModes(canvas)
        if (card.isVisible) {
            canvas.drawBitmap(art, caption, caption, paint)
            drawStory(canvas)
        } else {
            canvas.drawBitmap(art, emptySpace, Rect(0, 1000, WIDTH, 1259), paint)
        }
    }

    private fun drawModes(canvas: Canvas) {
        if (modeButtons.first().isSelected) return
        canvas.drawBitmap(art, emptySpace, Rect(0, 765, WIDTH, 1000), paint)
        val active = positions.getValue(modeButtons[0])
        for (button in modeButtons) {
            val area = positions.getValue(button)
            if (button.isSelected || button == modeButtons.first()) {
                canvas.drawBitmap(art, if (button.isSelected) active else inactive, area, paint)
                val icon = Rect(area.left + 32, 794, area.right - 32, 945)
                canvas.drawBitmap(art, icon, icon, paint)
            } else {
                canvas.drawBitmap(art, area, area, paint)
            }
        }
    }

    private fun drawStory(canvas: Canvas) {
        canvas.drawBitmap(art, emptySpace, Rect(0, 1069, WIDTH, 1259), paint)
        paint.color = 0xff40236b.toInt()
        canvas.drawRoundRect(45f, 1069f, 807f, 1259f, 35f, 35f, paint)
        paint.color = 0xff160c30.toInt()
        canvas.drawRoundRect(48f, 1072f, 804f, 1256f, 32f, 32f, paint)
        paint.color = 0xff40236b.toInt()
        canvas.drawRoundRect(279f, 1205f, 776f, 1224f, 10f, 10f, paint)
        paint.color = 0xff0c0620.toInt()
        canvas.drawRoundRect(282f, 1208f, 773f, 1221f, 7f, 7f, paint)
        if (progress > 0) {
            paint.color = 0xffffce86.toInt()
            val end = track.left + track.width() * progress / 100f
            canvas.drawRoundRect(280f, 1206f, end, 1223f, 9f, 9f, paint)
        }
    }

    companion object {
        const val WIDTH = 848
        const val TOP = 65
        const val BOTTOM = 1670
    }
}
