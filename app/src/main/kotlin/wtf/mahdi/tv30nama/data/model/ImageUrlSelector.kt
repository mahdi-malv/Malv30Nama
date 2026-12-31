package wtf.mahdi.tv30nama.data.model

import wtf.mahdi.tv30nama.domain.ImageSet

object ImageUrlSelector {
  /** Card-sized: medium, then small, then large, then cover. */
  fun poster(images: ImageSet): String? =
    listOf(images.posterMedium, images.posterSmall, images.posterLarge, images.cover).firstOrNull { !it.isNullOrBlank() }

  /** Hero/detail backdrop: cover, then the largest poster available. */
  fun backdrop(images: ImageSet): String? =
    listOf(images.cover, images.posterLarge, images.posterMedium, images.posterSmall).firstOrNull { !it.isNullOrBlank() }
}
