package com.advnotes.app.model

/** The picture file of a placed image, turned the way it lies on the page. */
val ImageBox.source: PageBackground get() = PageBackground(asset, rotation = rot)

/** Ids of everything on the page that is locked in place. */
val Page.lockedIds: Set<String> get() = if (locked.isEmpty()) emptySet() else locked.flatMapTo(HashSet()) { it.items }

/**
 * The page turned a quarter clockwise. Its width stays [PAGE_WIDTH], so everything on it is scaled with it.
 * Typed text, recordings and links stay upright and move to where they belong.
 */
fun Page.rotated(textHeight: (TextBox) -> Float): Page {
    val h = height
    val k = PAGE_WIDTH / h
    fun x(y: Float) = (h - y) * k
    fun y(x: Float) = x * k
    return copy(
        height = PAGE_WIDTH * k,
        background = background?.let { it.copy(rotation = (it.rotation + 90) % 360) },
        strokes = strokes.map { s ->
            val p = s.pts.copyOf()
            for (i in 0 until s.count) { p[i * 3] = x(s.y(i)); p[i * 3 + 1] = y(s.x(i)) }
            s.copy(pts = p, width = s.width * k)
        },
        images = images.map { im ->
            im.copy(x = x(im.y + im.h), y = y(im.x), w = im.h * k, h = im.w * k, rot = (im.rot + 90) % 360,
                crop = im.crop?.takeIf { it.size == 4 }?.let { (l, t, r, b) -> listOf(1 - b, l, 1 - t, r) })
        },
        texts = texts.map { t ->
            val th = textHeight(t)
            t.copy(x = x(t.y + th / 2) - t.width * k / 2, y = y(t.x + t.width / 2) - th * k / 2, width = t.width * k, size = t.size * k)
        },
        audios = audios.map { a -> a.copy(x = x(a.y + a.h / 2) - a.w * k / 2, y = y(a.x + a.w / 2) - a.h * k / 2, w = a.w * k, h = a.h * k) },
        links = links.map { it.copy(x = x(it.y), y = y(it.x)) },
    )
}

/** A copy with new ids, so both pages can be edited and deleted on their own. Files are shared. */
fun Page.duplicated(): Page {
    val ids = HashMap<String, String>()
    fun id(old: String) = newId().also { ids[old] = it }
    return copy(
        id = newId(), strokes = com.advnotes.app.ink.Stickers.fresh(strokes).also { l -> l.forEachIndexed { i, s -> ids[strokes[i].id] = s.id } }, texts = texts.map { it.copy(id = id(it.id)) },
        images = images.map { it.copy(id = id(it.id)) }, audios = audios.map { it.copy(id = id(it.id)) }, links = links.map { it.copy(id = newId()) },
    ).copy(locked = locked.map { l -> Lock(items = l.items.mapNotNull { ids[it] }) })
}
