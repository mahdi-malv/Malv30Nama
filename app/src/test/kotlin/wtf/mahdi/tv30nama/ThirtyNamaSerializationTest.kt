package wtf.mahdi.tv30nama

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.mahdi.tv30nama.data.api.continueItem
import wtf.mahdi.tv30nama.data.api.directLinks
import wtf.mahdi.tv30nama.data.api.filterGroups
import wtf.mahdi.tv30nama.data.api.filterParameters
import wtf.mahdi.tv30nama.data.api.hlsItems
import wtf.mahdi.tv30nama.data.api.homeFeed
import wtf.mahdi.tv30nama.data.api.lenientJson
import wtf.mahdi.tv30nama.data.api.menuEntries
import wtf.mahdi.tv30nama.data.api.resumePoint
import wtf.mahdi.tv30nama.data.api.streamServers
import wtf.mahdi.tv30nama.data.api.titleDetail
import wtf.mahdi.tv30nama.data.api.titlePage
import wtf.mahdi.tv30nama.data.api.titleSummary
import wtf.mahdi.tv30nama.data.api.userAccount
import wtf.mahdi.tv30nama.domain.AppException
import wtf.mahdi.tv30nama.domain.EpisodeRef
import wtf.mahdi.tv30nama.domain.FilterOption
import wtf.mahdi.tv30nama.domain.SkipKind
import wtf.mahdi.tv30nama.domain.TitleType

/** The samples are built from the fields the official app reads; none was captured from the live API. */
class ThirtyNamaSerializationTest {
  private fun parse(text: String) = lenientJson.parseToJsonElement(text)

  private val napoleon =
    """{"id":127707,"post_type":"post","options":{"free_stream":0},"info":{"year":2023,"time":{"default":158},"age":"R"},
      "title":{"english":"Napoleon 2023","local":"ناپلئون"},"plot":{"english":"Rise &amp; fall","local":""},
      "image":{"poster":{"webp":{"large":"https://i.example/l.webp"},"jpg":{"large":"https://i.example/l.jpg","medium":"https://i.example/m.jpg"}},
      "cover":{"webp":"https://i.example/c.webp","jpg":"https://i.example/c.jpg"}},
      "genre":[{"name":"Drama","slug":"drama"},{"name":"War"}],
      "score":{"imdb":{"score":6.4,"id":"tt13287846"},"30nama":{"score":0}},
      "cast":[{"name":"Joaquin Phoenix","as":"Napoleon","image":[]},{"as":"nobody"}],
      "crew":{"director":[{"name":"Ridley Scott"}],"creator":[]},
      "country":[{"name":"USA"}],"language":{"primary":{"name":"English"},"other":[{"name":"French"}]},"list":[]}"""

  @Test
  fun titleWithEverything() {
    val detail = titleDetail(parse(napoleon), "127707")
    val title = detail.summary
    assertEquals("Napoleon", title.title)
    assertEquals("ناپلئون", title.localTitle)
    assertEquals(TitleType.MOVIE, title.type)
    assertEquals("2023", title.year)
    assertEquals("Rise & fall", title.plot)
    assertEquals("6.4", title.imdbRating)
    assertNull(title.siteRating)
    assertEquals(listOf("Drama", "War"), title.genres)
    assertEquals("https://i.example/m.jpg", title.images.posterMedium)
    assertEquals("https://i.example/l.webp", title.images.posterLarge)
    assertEquals("https://i.example/c.webp", title.images.cover)
    assertEquals("tt13287846", detail.imdbId)
    assertEquals("158 min", detail.runtime)
    assertEquals(listOf("English", "French"), detail.languages)
    assertEquals("Napoleon", detail.cast.single().role)
    assertEquals("Director", detail.crew.single().role)
  }

  @Test
  fun emptyPlaceholdersInsteadOfObjects() {
    val title = titleSummary(parse("""{"id":"5","title":"1917","info":[],"plot":"","image":"","genre":"","score":[],"options":null}"""))!!
    assertEquals("1917", title.title)
    assertNull(title.plot)
    assertTrue(title.genres.isEmpty())
    assertEquals(TitleType.SERIES, titleSummary(parse("""{"id":5,"title":{"local":"x"},"info":{"seasons":"3"}}"""))!!.type)
  }

  @Test
  fun homeSkipsBrokenItemsAndEmptyRows() {
    val feed =
      homeFeed(
        parse(
          """{"hero_header":{"posts":[$napoleon]},"new_releases":[],"suggested":null,
          "movies":{"posts":{"0":$napoleon,"2":{"title":{"english":"no id"}},"3":"junk","4":null,"5":[1]}},"series":{"posts":""},"anime":"x"}"""
        )
      )
    assertEquals(1, feed.hero.size)
    assertEquals(listOf("movies"), feed.rows.map { it.id })
    assertEquals(1, feed.rows.single().items.size)
    assertTrue(homeFeed(parse("[]")).rows.isEmpty())
    assertThrows(AppException.Malformed::class.java) { homeFeed(parse("null")) }
  }

  @Test
  fun paging() {
    assertTrue(titlePage(parse("""{"posts":[1],"page":"1","pages":2}"""), 1).hasMore)
    assertFalse(titlePage(parse("""{"posts":[1],"page":2,"pages":"2"}"""), 2).hasMore)
    assertFalse(titlePage(parse("""{"posts":[1]}"""), 1).hasMore)
    assertFalse(titlePage(parse("""{"posts":[],"page":1,"pages":9}"""), 1).hasMore)
  }

  @Test
  fun continueWatching() {
    val item = continueItem(parse("""{"id":9,"title":{"english":"Dark"},"info":{"seasons":3,"time":{"default":"50"}},"data":{"progress":"40","season":2,"episode":"3","display_time":"x"}}"""))!!
    assertEquals(2 to 3, item.season to item.episode)
    assertEquals(0.4f, item.progress, 0.001f)
    assertEquals(3_000_000L, item.durationMs)
    assertEquals(0f, continueItem(parse("""{"id":9,"title":"Dark","data":[]}"""))!!.progress, 0f)
  }

  @Test
  fun menuFiltersServersAndAccount() {
    val menu = menuEntries(parse("""{"categories":[{"slug":"movies","name":"Movies"},{"slug":"coming-soon","name":"Soon"}],"genres":{"4":{"slug":"sci-fi"}}}"""))
    assertEquals(listOf("Movies", "Sci fi"), menu.map { it.title })

    val filters = filterGroups(parse("""{"age":["R",18],"genre":[{"name":"Drama","value":7}],"imdb_rate":[{"name":7,"value":"7"}],"year":"","junk":3}"""))
    assertEquals(listOf("genre", "imdb_rate", "age"), filters.map { it.key })
    assertEquals(FilterOption("18", "18"), filters[2].options[1])
    assertEquals(FilterOption("Drama", "7"), filters[0].options.single())

    assertEquals(listOf("de" to "Germany", "fr" to "fr"), streamServers(parse("""[{"id":"de","name":"Germany"},"fr",{}]""")).map { it.id to it.name })
    assertNull(userAccount(parse("[]")))
  }

  // Shapes below were seen in live answers on 2026-12-30.
  @Test
  fun liveFilterParameters() {
    val filters =
      filterGroups(parse("""{"genre":[{"name":"Drama","value":"drama"}],"imdb_rate":[{"name":"Above 8.5","value":8.5}],"min_year":1890,"max_year":2026,"cast":"ENTER_NAME","quality":[{"name":"4K","value":"4K"}],"x265":[{"name":"All","value":""},{"name":"x265","value":"true"}]}"""))
    assertEquals(listOf("genre", "min_year", "imdb_rate", "x265"), filters.map { it.key })
    assertEquals(listOf("2026", "2025", "2022", "2020"), filters[1].options.take(4).map { it.value })
    assertEquals(listOf(FilterOption("x265", "true")), filters[3].options)
    assertEquals(
      """{"genre":["crime","drama"],"min_year":"2020"}""",
      filterParameters(mapOf("genre" to listOf("crime", "drama"), "min_year" to listOf("2020"), "age" to emptyList())).toString(),
    )
  }

  @Test
  fun liveTitle() {
    val json =
      """{"id":12976,"post_type":"title","options":{"title_type":"anime","is_series":true},"info":{"seasons":null,"year":2013},
      "title":{"english":"Attack on Titan 2013","local":null},"plot":{"english":"Her parents\\' death."},
      "score":{"imdb":{"link":"https://www.imdb.com/title/tt5753856","score":8.7}},"language":{"primary":{"name":"German"},"others":null},
      "list":{"watchlist":1,"favorite":3876}}"""
    val detail = titleDetail(parse(json), "12976")
    assertEquals(TitleType.SERIES, detail.summary.type)
    assertEquals("Attack on Titan", detail.summary.title)
    assertEquals("Her parents' death.", detail.summary.plot)
    assertEquals("tt5753856", detail.imdbId)
    assertEquals(listOf("German"), detail.languages)
    // Those are counts over all users, not this user's lists.
    assertTrue(detail.lists.isEmpty())
  }

  @Test
  fun hlsEpisode() {
    val stream =
      parse(
        """{"continue_watching":{"file_id":77,"time":"90"},"hls":[
        {"info":{"file_id":77,"season":1,"episode":"2","episode_number":2},
         "options":{"intro_start":"00:01:00","intro_end":"00:02:30","previously_start":"","previously_end":null,"end":"00:50:00","token":"ot"},
         "file":{"m3u8":[{"label":"Auto","default":"https://s.example/a.m3u8","2ch":"https://s.example/a2.m3u8"},{"label":"1080p","default":"https://s.example/b.m3u8"}],
                 "subtitle":{"fa":"https://s.example/fa.vtt","en":""}}},
        {"info":{"file_id":78},"file":[]},"junk"]}"""
      )
    val item = hlsItems(stream).single()
    assertEquals(EpisodeRef(1, 2), EpisodeRef(item.season!!, item.episode!!))
    assertEquals(listOf(null, "2ch", null), item.variants.map { it.audio })
    assertEquals(listOf("fa"), item.subtitles.map { it.language })
    val skip = item.skipRanges.single()
    assertEquals(Triple(SkipKind.INTRO, 60_000L, 150_000L), Triple(skip.kind, skip.startMs, skip.endMs))
    assertEquals(90_000L, resumePoint(stream)!!.positionMs)
    assertNull(resumePoint(parse("""{"continue_watching":[]}""")))
    assertTrue(hlsItems(parse("[]")).isEmpty())
  }

  @Test
  fun movieDownloads() {
    val links =
      directLinks(
        parse(
          """[{"id":1,"season":null,"season_int":0,"first_episode":"0","quality":"2160p WEB-DL","size":"18.2 GB","encoder":"PSA","persian_subtitle":"1","tags":["HDR"],"link":"https://d.example/n.2160p.mkv"},
          {"id":2,"quality":"720p","link":{"url":"https://d.example/n.720p.mkv"}},{"id":3,"link":""},7]"""
        )
      )
    assertEquals(2, links.size)
    assertNull(links[0].episode)
    assertTrue(links[0].persianSubtitle)
    assertEquals(listOf("HDR"), links[0].tags)
  }

  @Test
  fun seriesDownloadsInEveryPlausibleLinkShape() {
    fun episodes(link: String, range: String = """"first_episode":3,"last_episode":4,""") =
      directLinks(parse("""{"seasons":[{"id":1,"season":"Season 2","season_int":2,$range"quality":"1080p","link":$link}]}""")).map { it.season to it.episode }

    val expected = listOf<Pair<Int?, Int?>>(2 to 3, 2 to 4)
    assertEquals(expected, episodes("""["https://d.example/a.mkv","https://d.example/b.mkv"]"""))
    assertEquals(expected, episodes("""{"3":"https://d.example/a.mkv","4":"https://d.example/b.mkv"}"""))
    assertEquals(expected, episodes("""[{"episode":3,"link":"https://d.example/a.mkv"},{"episode":"4","url":"https://d.example/b.mkv"}]"""))
    assertEquals(expected, episodes("""["https://d.example/x.S02E03.mkv","https://d.example/x.s02e04.mkv"]""", ""))
    assertEquals(listOf<Pair<Int?, Int?>>(2 to 3), episodes(""""https://d.example/a.mkv"""", """"first_episode":3,"last_episode":3,"""))
    // A whole-season link can't be assigned to an episode.
    assertTrue(episodes(""""https://d.example/season2/"""").isEmpty())
  }

  @Test
  fun nestedEpisodesInheritTheirSeason() {
    val links = directLinks(parse("""{"url":"https://site.example/title","list":[{"season_int":1,"quality":"720p","episodes":[{"episode":5,"url":"https://d.example/5.mkv"}]}]}"""))
    val link = links.single()
    assertEquals(Triple(1, 5, "720p"), Triple(link.season, link.episode, link.quality))
  }
}
