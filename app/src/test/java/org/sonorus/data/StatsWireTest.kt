package org.sonorus.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.sonorus.data.model.StatsDecades
import org.sonorus.data.model.StatsHabits
import org.sonorus.data.model.StatsLibrary
import org.sonorus.data.model.StatsItemResponse
import org.sonorus.data.model.StatsOverview
import org.sonorus.data.model.StatsPage

/**
 * The statistics endpoints, decoded from bodies a running server wrote (2026-12-10,
 * shortened). They carry fields the app does not declare and nulls where a period or
 * a record is empty; neither may throw.
 */
class StatsWireTest {

    @Test
    fun `an overview gives the line and the list counts`() {
        val body = """
            {"ok":true,"period":{"range":"month","key":"2026-11","first":"2026-07","current":"2026-12",
             "firstPlay":"2026-07-25 02:38:51"},"media":["music","spoken","video"],
             "totals":{"plays":2342,"seconds":608373,"activeDays":30,"tracks":1351,"artists":275,
             "albums":604,"discovered":413},
             "lists":{"tracks":1351,"artists":275,"albums":604,"podcasts":0,"books":0,"dramas":1,
             "movies":5,"shows":5,"genres":235},
             "chart":[{"key":"2026-11-01","plays":22,"seconds":9668}],
             "kinds":{"music":{"plays":2247,"seconds":478041}},
             "lifetime":{"plays":7953,"seconds":2100538,"bestDay":{"day":"2026-09-27","seconds":49170}}}
        """
        val o = ApiJson.decodeFromString<StatsOverview>(body)
        assertEquals("2026-11", o.period.key)
        assertEquals("2026-07", o.period.first)
        assertEquals(608373.0, o.totals.seconds, 0.0)
        assertEquals(30, o.totals.activeDays)
        assertEquals(235, o.lists["genres"])
        assertEquals(0, o.lists["podcasts"])
    }

    @Test
    fun `an overview carries the general numbers, the kinds and the lifetime`() {
        val body = """
            {"ok":true,"period":{"range":"month","key":"2026-11","firstPlay":"2026-07-25 02:38:51"},
             "media":["music"],
             "totals":{"plays":2247,"seconds":478041,"activeDays":29,"tracks":1351,"artists":275,
             "albums":604,"discovered":413},
             "lists":{"tracks":1351},
             "kinds":{"music":{"plays":2247,"seconds":478041},"podcast":{"plays":0,"seconds":0},
             "book":{"plays":0,"seconds":0},"drama":{"plays":1,"seconds":3146},
             "movie":{"plays":8,"seconds":25212},"show":{"plays":86,"seconds":101974}},
             "lifetime":{"plays":7671,"seconds":1559685,"activeDays":127,"days":139,
             "bestDay":{"day":"2026-09-27","seconds":44689},
             "average":{"day":11220.755395683453,"activeDay":12280.984251968504,"play":203.3222526398123,
             "playsPerDay":55.18705035971223}}}
        """
        val o = ApiJson.decodeFromString<StatsOverview>(body)
        assertEquals(listOf("music"), o.media)
        assertEquals(413, o.totals.discovered)
        assertEquals(604, o.totals.albums)
        assertEquals(6, o.kinds.size)
        assertEquals(86, o.kinds["show"]?.plays)
        assertEquals(7671, o.lifetime.plays)
        assertEquals("2026-09-27", o.lifetime.bestDay?.day)
        assertEquals(55.187, o.lifetime.average.playsPerDay, 0.001)
    }

    @Test
    fun `decades decode, with a song without a year as null`() {
        val body = """
            {"ok":true,"period":{"range":"all","key":"","first":"","current":"","firstPlay":"2026-07-25 02:38:51"},
             "decades":[{"decade":1950,"plays":0,"seconds":8},{"decade":1970,"plays":1317,"seconds":296559},
             {"decade":null,"plays":4,"seconds":812}]}
        """
        val d = ApiJson.decodeFromString<StatsDecades>(body).decades
        assertEquals(3, d.size)
        assertEquals(1950, d[0].decade)
        assertNull(d[2].decade)
        assertEquals(296559.0, d[1].seconds, 0.0)
    }

    @Test
    fun `the library decodes into the shapes the other screens use`() {
        val body = """
            {"ok":true,"period":{"range":"month","key":"2026-11"},
             "library":{"tracks":12064,"artists":447,"albums":1013,"singles":110,"genres":300,"missing":23,
             "duration":2797452.702004216,"size":658263824427},
             "coverage":{"heard":1028,"total":12064},
             "spoken":{"podcasts":{"shows":2,"episodes":691,"duration":2280993.410612245,"unplayed":35},
             "books":{"books":25,"duration":1816716.3646258505,"authors":11,"open":22},
             "dramas":{"books":140,"duration":578971.246154195,"authors":6,"open":133}}}
        """
        val l = ApiJson.decodeFromString<StatsLibrary>(body)
        assertEquals(12064, l.library.tracks)
        assertEquals(658263824427L, l.library.size)
        assertEquals(1028, l.coverage.heard)
        assertEquals(691, l.spoken.podcasts.episodes)
        assertEquals(133, l.spoken.dramas.open)
    }

    @Test
    fun `habits decode, and an empty period has no records`() {
        val full = """
            {"ok":true,"period":{"range":"week","key":"2026-11-30","first":"2026-07-20","current":"2026-12-07",
             "firstPlay":"2026-07-25 02:38:51"},"media":["video"],
             "days":[{"day":"2026-11-30","plays":1,"seconds":1745},{"day":"2026-12-01","plays":3,"seconds":8919}],
             "hours":[1827,560,0,0,0,0,0,0,0,0,0,0,910,3181,4300,608,2979,893,3502,9275,6174,7220,5483,5961],
             "weekdays":[1745,8919,4182,8641,6002,14432,8952],
             "records":{"seconds":52873,"activeDays":7,"elapsedDays":7,"perActiveDay":7553.285714285715,
             "streak":{"days":7,"from":"2026-11-30","to":"2026-12-06"},
             "bestDay":{"day":"2026-12-05","plays":5,"seconds":14432},
             "bestWeek":{"key":"2026-11-30","seconds":52873}}}
        """
        val h = ApiJson.decodeFromString<StatsHabits>(full)
        assertEquals(24, h.hours.size)
        assertEquals(7, h.weekdays.size)
        assertEquals(7, h.records.streak?.days)
        assertEquals("2026-12-05", h.records.bestDay?.day)
        assertEquals("2026-11-30", h.records.bestWeek?.key)

        val empty = """
            {"ok":true,"period":{"range":"day","key":"2026-07-01","first":"2026-07-25","current":"2026-12-10",
             "firstPlay":"2026-07-25 02:38:51"},"media":["music"],"days":[],
             "hours":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0],"weekdays":[0,0,0,0,0,0,0],
             "records":{"seconds":0,"activeDays":0,"elapsedDays":0,"perActiveDay":0,
             "streak":null,"bestDay":null,"bestWeek":null}}
        """
        val e = ApiJson.decodeFromString<StatsHabits>(empty)
        assertTrue(e.days.isEmpty())
        assertNull(e.records.streak)
        assertNull(e.records.bestDay)
    }

    @Test
    fun `a page of every shape decodes`() {
        val artists = """
            {"ok":true,"period":{"range":"month","key":"2026-11"},"list":"artists","offset":0,"total":275,
             "items":[{"id":3,"title":"Warren Zevon","sub":null,"tracks":80,
             "cover":"/covers/artist-3-1785001392912.jpg","plays":306,"seconds":63229,"rank":1,"covers":[]}]}
        """
        val a = ApiJson.decodeFromString<StatsPage>(artists)
        assertEquals(275, a.total)
        assertEquals(80, a.items[0].tracks)
        assertNull(a.items[0].sub)

        val genres = """
            {"ok":true,"list":"genres","offset":0,"total":235,"items":[{"id":1,"title":"Rock","sub":null,
             "artists":55,"cover":"/covers/album-290.jpg","plays":517,"seconds":106560,"rank":1,
             "covers":["/covers/album-290.jpg","/covers/album-849.jpg","/covers/album-850.jpg","/covers/album-851.jpg"]}]}
        """
        val g = ApiJson.decodeFromString<StatsPage>(genres)
        assertEquals(4, g.items[0].covers.size)
        assertEquals(55, g.items[0].artists)

        val shows = """
            {"ok":true,"list":"shows","offset":0,"total":5,"items":[{"id":86,"title":"Archer","sub":null,
             "cover":"/video-art/l-c93dbb0eba61ba0f9e99.jpg","episodes":40,"plays":52,"seconds":45271,"rank":1}]}
        """
        assertEquals(40, ApiJson.decodeFromString<StatsPage>(shows).items[0].episodes)
    }

    @Test
    fun `an item not heard in the period has no place, and a quiet month no rank`() {
        val body = """
            {"ok":true,"period":{"range":"day","key":"2026-12-10","first":"2026-07-25","current":"2026-12-10",
             "firstPlay":"2026-07-25 02:38:51"},"list":"tracks",
             "item":{"id":2307,"title":"Purple Sky","sub":"Kid Rock","albumId":188,"artistId":46,
             "cover":"/covers/album-188.jpg"},
             "inPeriod":null,
             "total":{"plays":32,"seconds":6833,"starts":37,"skips":5,"firstPlay":"2026-10-07 12:33:48",
             "lastPlay":"2026-11-28 19:45:29"},
             "weeks":[{"key":"2026-10-05","seconds":739},{"key":"2026-10-12","seconds":247}],
             "months":[{"key":"2026-10","rank":31,"seconds":1232},{"key":"2026-11","rank":1,"seconds":5601},
             {"key":"2026-12","rank":null,"seconds":0}],
             "habit":{"weekday":2,"hour":15}}
        """
        val r = ApiJson.decodeFromString<StatsItemResponse>(body)
        assertNull(r.inPeriod)
        assertEquals(188, r.item.albumId)
        assertEquals(5, r.total.skips)
        assertNull(r.months[2].rank)
        assertEquals(31, r.months[0].rank)
        assertEquals(2, r.habit?.weekday)
    }
}
