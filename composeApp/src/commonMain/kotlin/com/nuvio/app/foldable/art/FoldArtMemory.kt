package com.nuvio.app.foldable.art

import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.memory.MemoryCache

/** A picture this large is a page's art: one in 4K takes as much memory as a hundred posters. */
private const val PageArtBytes = 8L * 1024 * 1024

private const val CardShare = 0.20
private const val PageArtShare = 0.08

/** Keeps page art apart from the posters, so that a few 4K heroes do not push out the cards that have to survive a fold. */
@OptIn(ExperimentalCoilApi::class)
internal class FoldArtMemory(private val cards: MemoryCache, private val pageArt: MemoryCache) : MemoryCache {
    constructor(context: PlatformContext) : this(
        cards = MemoryCache.Builder().maxSizePercent(context, CardShare).build(),
        pageArt = MemoryCache.Builder().maxSizePercent(context, PageArtShare).build(),
    )

    override val size get() = cards.size + pageArt.size
    override val initialMaxSize = cards.maxSize + pageArt.maxSize
    override var maxSize = initialMaxSize
        set(value) {
            field = value
            cards.maxSize = value * cards.initialMaxSize / initialMaxSize
            pageArt.maxSize = value * pageArt.initialMaxSize / initialMaxSize
        }
    override val keys get() = cards.keys + pageArt.keys

    override fun get(key: MemoryCache.Key) = cards[key] ?: pageArt[key]

    override fun set(key: MemoryCache.Key, value: MemoryCache.Value) {
        val (home, other) = if (value.image.size >= PageArtBytes) pageArt to cards else cards to pageArt
        other.remove(key)
        home[key] = value
    }

    override fun remove(key: MemoryCache.Key) = cards.remove(key) or pageArt.remove(key)

    override fun trimToSize(size: Long) {
        pageArt.trimToSize((size - cards.size).coerceAtLeast(0))
        cards.trimToSize(size)
    }

    override fun clear() {
        cards.clear()
        pageArt.clear()
    }
}
