package tv.aliosa

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Una tarjeta: carátula (vertical) o canal (apaisada). `value` es el Item o Channel que representa. */
data class Card(val id: String, val name: String, val image: String?, val progress: Int, val value: Any)

/** Una fila de tarjetas. Sin título, continúa la fila de arriba. */
data class Row(val title: String?, val cards: List<Card>, val layout: Int)

/** Tarjeta que debe tener el foco al pintar la lista. */
data class Spot(val row: Int, val card: Int)

/** Al bajar de fila, la fila enfocada se coloca siempre arriba. */
class RowsLayoutManager(context: Context) : LinearLayoutManager(context) {

    /** Arriba y abajo llevan a la tarjeta que está justo encima o debajo, no a la punta de la fila. */
    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val step = when (direction) {
            View.FOCUS_UP -> -1
            View.FOCUS_DOWN -> 1
            else -> return null
        }
        val row = findContainingItemView(focused) ?: return null
        return findViewByPosition(getPosition(row) + step)?.let { nearest(it, focused) }
    }

    /** Lo mismo cuando la otra fila aún no estaba en pantalla y se acaba de colocar. */
    override fun onFocusSearchFailed(
        focused: View, direction: Int, recycler: RecyclerView.Recycler, state: RecyclerView.State
    ): View? {
        val found = super.onFocusSearchFailed(focused, direction, recycler, state)
        return onInterceptFocusSearch(focused, direction) ?: found
    }

    private fun nearest(row: View, focused: View): View? {
        val cards = row.findViewById<RecyclerView>(R.id.cards) ?: return null
        val x = (focused.left + focused.right) / 2
        return (0 until cards.childCount).map { cards.getChildAt(it) }
            .minByOrNull { abs((it.left + it.right) / 2 - x) }
    }

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean
    ): Boolean {
        val dy = getDecoratedTop(child) - paddingTop
        if (dy == 0) return false
        if (immediate) parent.scrollBy(0, dy) else parent.smoothScrollBy(0, dy)
        return true
    }
}

/** Las tarjetas de una fila. Con la tecla mantenida se va siempre a la de al lado, sin saltar a otra fila. */
class CardsLayoutManager(context: Context) : LinearLayoutManager(context, HORIZONTAL, false) {

    private fun target(focused: View, direction: Int): Int? {
        val step = when (direction) {
            View.FOCUS_LEFT -> -1
            View.FOCUS_RIGHT -> 1
            else -> return null
        }
        return findContainingItemView(focused)?.let { getPosition(it) + step }
    }

    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        val next = target(focused, direction) ?: return null
        return if (next !in 0 until itemCount) focused else findViewByPosition(next)
    }

    override fun onFocusSearchFailed(
        focused: View, direction: Int, recycler: RecyclerView.Recycler, state: RecyclerView.State
    ): View? {
        val found = super.onFocusSearchFailed(focused, direction, recycler, state)
        val next = target(focused, direction) ?: return found
        return findViewByPosition(next) ?: focused
    }
}

class RowsAdapter(
    private val rows: List<Row>,
    private var focus: Spot?,
    private val onFocus: (Row, Card) -> Unit = { _, _ -> },
    private val onClick: (Row, Card) -> Unit
) : RecyclerView.Adapter<RowsAdapter.Holder>() {

    /** Por qué tarjeta iba cada fila, para encontrarla igual al volver a ella. */
    private val lastCard = mutableMapOf<Int, Int>()

    private val shownRows = mutableSetOf<Holder>()

    /** Las filas comparten las tarjetas que salen de la pantalla en vez de crear otras. */
    private val pool = RecyclerView.RecycledViewPool().apply {
        rows.map { it.layout }.distinct().forEach { setMaxRecycledViews(it, 16) }
    }

    class Holder(v: View, pool: RecyclerView.RecycledViewPool) : RecyclerView.ViewHolder(v) {
        var row = 0
        val label: TextView = v.findViewById(R.id.label)
        val cards: RecyclerView = v.findViewById<RecyclerView>(R.id.cards).apply {
            layoutManager = CardsLayoutManager(v.context)
            setRecycledViewPool(pool)
            isFocusable = false
            itemAnimator = null
        }
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_cards, parent, false), pool)

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        holder.row = position
        shownRows += holder
        holder.label.text = row.title
        holder.label.visibility = if (row.title == null) View.GONE else View.VISIBLE
        val start = focus?.takeIf { it.row == position }?.card ?: -1
        if (start >= 0) focus = null // solo la primera vez, para no robar el foco al moverse
        holder.cards.adapter = CardAdapter(row, start, { r, c ->
            lastCard[position] = r.cards.indexOf(c)
            onFocus(r, c)
        }, onClick)
        val seen = maxOf(start, lastCard[position] ?: 0)
        if (seen > 0) {
            if (Phone.on) (holder.cards.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(seen, 0)
            else holder.cards.scrollToPosition(seen)
        }
    }

    /** Con el dedo no hay foco: se recuerda hasta dónde se había deslizado la fila. */
    override fun onViewRecycled(holder: Holder) {
        shownRows -= holder
        if (Phone.on) lastCard[holder.row] = (holder.cards.layoutManager as LinearLayoutManager)
            .findFirstCompletelyVisibleItemPosition().coerceAtLeast(0)
    }

    /** Pone al día lo que echan en los canales a la vista, sin mover nada. */
    fun refreshProgrammes() = shownRows.forEach { it.cards.adapter?.run { notifyItemRangeChanged(0, itemCount, PROGRAMME) } }

    /** En la tele, bajando muy deprisa, alguna fila volvía a la pantalla sin sus tarjetas: se vuelven a colocar. */
    override fun onViewAttachedToWindow(holder: Holder) {
        holder.cards.post { if (holder.cards.childCount == 0) holder.cards.requestLayout() }
    }
}

class CardAdapter(
    private val row: Row,
    private var focusPosition: Int,
    private val onFocus: (Row, Card) -> Unit,
    private val onClick: (Row, Card) -> Unit
) : RecyclerView.Adapter<CardAdapter.Holder>() {

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val frame: View = v.findViewById(R.id.frame) ?: v // lo que crece con el foco: el nombre de debajo no se mueve
        val image: ImageView = v.findViewById(R.id.image)
        val name: TextView = v.findViewById(R.id.name)
        val bigName: TextView? = v.findViewById(R.id.bigName)
        val progress: ProgressBar? = v.findViewById(R.id.progress)
        val programme: TextView? = v.findViewById(R.id.programme) // solo en el móvil: en la tele lo dice la cabecera
    }

    override fun getItemCount() = row.cards.size

    override fun getItemViewType(position: Int) = row.layout

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(viewType, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int, changes: List<Any>) {
        if (changes.isEmpty()) onBindViewHolder(holder, position) else showProgramme(holder, row.cards[position])
    }

    private fun showProgramme(holder: Holder, card: Card) {
        if (holder.programme == null || card.value !is Channel) return
        val now = Guide.now(card.value.guide)
        holder.programme.text = now?.title ?: "En directo"
        holder.progress?.visibility = if (now == null) View.INVISIBLE else View.VISIBLE
        holder.progress?.progress = now?.progress() ?: 0
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val card = row.cards[position]
        val v = holder.itemView
        v.contentDescription = card.name
        holder.name.text = card.name
        holder.image.setBackgroundColor(Color.TRANSPARENT)
        holder.bigName?.text = card.name
        holder.bigName?.visibility = View.VISIBLE // hasta que llega la imagen
        Images.load(card.image, holder.image) { bmp ->
            holder.bigName?.visibility = View.INVISIBLE
            if (card.value is Channel) {
                Images.background(card.image, bmp)?.let { holder.image.setBackgroundColor(it) }
            }
        }
        holder.progress?.let {
            it.visibility = if (card.progress in 1..99) View.VISIBLE else View.GONE
            it.progress = card.progress
        }
        showProgramme(holder, card)
        zoomOnFocus(v, if (row.layout == R.layout.card_wide) 1.05f else 1.08f, holder.frame) { onFocus(row, card) }
        v.setOnClickListener { onClick(row, card) }
        if (position == focusPosition) {
            focusPosition = -1
            v.post { v.requestFocus() }
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.image.tag = null // si su imagen aún no ha llegado, ya no hace falta
        holder.frame.animate().cancel()
        holder.frame.scaleX = 1f
        holder.frame.scaleY = 1f
        holder.frame.elevation = 0f
    }
}

private const val PROGRAMME = "programa"

/** Lo enfocado crece un poco, para que siempre se vea dónde se está. */
fun zoomOnFocus(v: View, scale: Float, what: View = v, onFocus: () -> Unit = {}) {
    v.setOnFocusChangeListener { _, focused ->
        val s = if (focused) scale else 1f
        what.animate().scaleX(s).scaleY(s).setDuration(120).start()
        what.elevation = if (focused) 12f else 0f
        if (focused) onFocus()
    }
}
