package com.fabiohuntter.huntterconnect.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Identidade visual HUNTTER CONNECT: "Dark Premium Futurista".
 * Preto, azul-marinho, azul elétrico e ciano; painéis de vidro escuro com borda iluminada;
 * textos metálicos (prata) e azul brilhante. Todas as telas usam somente estas funções,
 * para o visual ficar igual em todo o app.
 */
object HuntterUi {
    const val BLACK = 0xFF02050D.toInt()
    const val NAVY = 0xFF081634.toInt()
    const val NAVY_LIGHT = 0xFF0E2A5C.toInt()
    const val ELECTRIC = 0xFF1F6BFF.toInt()
    const val CYAN = 0xFF2FD8FF.toInt()
    const val TEXT = 0xFFF2F6FC.toInt()
    const val MUTED = 0xFFAEBED5.toInt()
    const val SILVER_TOP = 0xFFFFFFFF.toInt()
    const val SILVER_MID = 0xFF7F8B9D.toInt()
    const val SILVER_LOW = 0xFFE6ECF3.toInt()
    const val AMBER = 0xFFFFC24A.toInt()

    private fun Context.px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    /** Fundo das telas: azul-marinho no topo escurecendo até o preto. */
    fun screenBackground() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xFF0B1E46.toInt(), 0xFF050B1A.toInt(), BLACK)
    )

    /** Painel de vidro escuro com borda azul iluminada. */
    fun glass(ctx: Context, radiusDp: Int = 18, strokeAlpha: Int = 0x66): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xE6122A57.toInt(), 0xD90A1530.toInt())
        ).apply {
            cornerRadius = ctx.px(radiusDp).toFloat()
            setStroke(ctx.px(1), Color.argb(strokeAlpha, 0x2F, 0xA8, 0xFF))
        }

    /** Brilho azul em volta do painel (sombra colorida, Android 9+). */
    fun glow(view: View, elevationDp: Int = 6) {
        view.elevation = view.context.px(elevationDp).toFloat()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.outlineSpotShadowColor = CYAN
            view.outlineAmbientShadowColor = ELECTRIC
        }
    }

    /** Efeito de toque (onda ciano) por cima do fundo. */
    fun touchable(view: View, background: GradientDrawable) {
        view.background = RippleDrawable(ColorStateList.valueOf(Color.argb(0x55, 0x2F, 0xD8, 0xFF)), background, null)
        view.isClickable = true
        view.isFocusable = true
    }

    fun text(ctx: Context, value: String, sizeSp: Float, color: Int = TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        setLineSpacing(0f, 1.12f)
    }

    /** Título em itálico pesado, como no logo. */
    private fun brandText(ctx: Context, value: String, sizeSp: Float) = TextView(ctx).apply {
        text = value
        textSize = sizeSp
        typeface = Typeface.create(Typeface.create("sans-serif-black", Typeface.NORMAL), Typeface.ITALIC)
        letterSpacing = 0.04f
        includeFontPadding = false
        gravity = Gravity.CENTER
    }

    /** "HUNTTER" em metal prateado. */
    fun silverTitle(ctx: Context, value: String, sizeSp: Float) = brandText(ctx, value, sizeSp).apply {
        setTextColor(SILVER_TOP)
        val h = textSize * 1.1f
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(SILVER_TOP, 0xFFC3CDDA.toInt(), SILVER_MID, SILVER_LOW),
            floatArrayOf(0f, 0.48f, 0.56f, 1f), Shader.TileMode.CLAMP
        )
    }

    /** "CONNECT" em azul elétrico → ciano, com brilho. */
    fun blueTitle(ctx: Context, value: String, sizeSp: Float) = brandText(ctx, value, sizeSp).apply {
        setTextColor(CYAN)
        val w = paint.measureText(value)
        paint.shader = LinearGradient(0f, 0f, w, 0f, ELECTRIC, CYAN, Shader.TileMode.CLAMP)
        setShadowLayer(ctx.px(8).toFloat(), 0f, 0f, Color.argb(0xAA, 0x2F, 0xA8, 0xFF))
    }

    /** Ícone vetorial tingido de ciano dentro de um círculo de vidro. */
    fun iconBadge(ctx: Context, iconRes: Int, sizeDp: Int = 46, tint: Int = CYAN) = ImageView(ctx).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        val pad = ctx.px(sizeDp / 4)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            colors = intArrayOf(0xFF14336E.toInt(), 0xFF081634.toInt())
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = ctx.px(sizeDp).toFloat() * 0.7f
            setStroke(ctx.px(1), Color.argb(0x88, 0x2F, 0xD8, 0xFF))
        }
        layoutParams = LinearLayout.LayoutParams(ctx.px(sizeDp), ctx.px(sizeDp))
    }

    /** Selo pequeno, por exemplo "EM DESENVOLVIMENTO". */
    fun chip(ctx: Context, value: String, color: Int = AMBER) = TextView(ctx).apply {
        text = value
        textSize = 9.5f
        setTextColor(color)
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        letterSpacing = 0.06f
        val h = ctx.px(8); val v = ctx.px(3)
        setPadding(h, v, h, v)
        background = GradientDrawable().apply {
            cornerRadius = ctx.px(20).toFloat()
            setColor(Color.argb(0x22, Color.red(color), Color.green(color), Color.blue(color)))
            setStroke(ctx.px(1), Color.argb(0x99, Color.red(color), Color.green(color), Color.blue(color)))
        }
    }

    fun matchWrap(ctx: Context, bottomMarginDp: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = ctx.px(bottomMarginDp)
        }
}
