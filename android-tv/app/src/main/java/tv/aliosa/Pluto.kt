package tv.aliosa

import java.text.Normalizer

/**
 * Los canales en español de Pluto TV en España, cada uno en su categoría. Se ven en la página oficial de Pluto,
 * dentro de la app (`OfficialPage`): es gratis y no pide registro. Los que ya traía la lista de IPTV-org no se
 * repiten: conservan su señal, pasan a la categoría de aquí y la página queda detrás, de respaldo.
 */
object Pluto {
    private const val PAGE = "https://pluto.tv/es/watch/live-tv/"
    private const val LOGOS = "https://images.pluto.tv/channels/"

    private class Entry(val number: String, val id: String, val name: String)

    /**
     * Su web el 2026-12-29: número de la página, identificador y nombre, en el orden en que salen. Faltan a
     * propósito CNN Headlines y CBS News, que son en inglés. Pluto cambia canales cada mes: si uno desaparece,
     * su página da error y la app vuelve a la lista de canales.
     */
    private val catalogue: Map<String, List<Entry>> = mapOf(
        "Movies" to """
            29330 68d566603d3a9580eb461251 Paramount Network de Pluto TV
            31201 5f1ac1f1b66c76000790ef27 Pluto TV Cine Estelar
            29353 61373bb45168fe000773eecd Pluto TV Cine Clásico
            29422 6385e82900ab2e000768a058 Pluto TV Western
            29402 5f1ac8099c49f600076579b2 Pluto TV Cine Comedia
            29336 5f1ac9a2d3611d0007a844bb Pluto TV Cine Romántico
            29314 5f1ac947dcd00d0007937c08 Pluto TV Cine Drama
            29311 5f1ac2591dd8880007bb7d6d Pluto TV Cine Acción
            31321 5f1ac8a87cd38d000745d7cf Pluto TV Thrillers
            29310 645a309c5a0cd5000873f609 Pluto TV Catástrofes
            32841 5f984b18dfe75800070e8645 Pluto TV Cine Navideño
            29321 60cc807324d60a0007708dc8 Pluto TV Cine de autor
            26990 6086d3f420fc8500075f8dbf Runtime
            29292 676e7b4a4bd636000819c6a7 SensaCine TV x Pluto
        """,
        "Series" to """
            30574 5f1acd36779de70007a680d1 Curro Jiménez
            27341 5f1acce7f17797000718f9be Ana y los 7
            29065 6812206e1b3e3be031a5c363 Águila Roja
            19762 65b91e530d9ab40008340d8d Al salir de clase
            29894 683457aebbc703dfd45a89eb Merlí
            19793 65dded6966eec80008947157 ¡Llama a la Comadrona!
            29341 60dafb9a0df1ba000758d37b BBC Series
            30912 67c7249be979b84e78ca43ff Los Mosqueteros
            29862 657868a7a620e30008fdbfeb Embrujadas
            20582 6245c03922d9d4000760d205 Melrose Place
        """,
        "Telenovelas" to """
            30780 662a69daa0a74e00087a1c72 Pluto TV Telenovelas Clásicas
            31147 69c5100c3d2597380f0f6422 Gata salvaje
            32517 6a9a8fbd8cc64f2b2b40c83c Rebelde
            29150 6475bfec536e0c0008858e9f Pluto TV K-Drama
        """,
        "Crime" to """
            27349 60c343007bcabe0007242aa6 El Comisario
            19012 5f1aca8310a30e00074fab92 Los Asesinatos de Midsomer
            19496 6304f530440dc90007f514d3 Poirot & Miss Marple
            19058 619b9f16b8fee4000832d447 El Detective Endeavour
            29955 6682bd9b8768aa0008f25be5 Los misterios de Murdoch
            32346 6a43d63071cbfff7dca61d23 Los Misteriosos asesinatos de Miss Fisher
            32691 67b4aff37d8025b161069365 NCIS
            20514 6578808014fbe400086e21bc Medium
            19790 61bb2814ac085a00074309a6 Unidad de investigación
            19947 66d71c656b63480008cf0427 Cherif
            20081 66d71f8ee5de930008016f83 Alice Nevers
            30919 6964d2179ba4ac18051a18ce Léo Mattéï: Brigada de protección
            29576 6745f0643a61d40008a61510 Rookie Blue
            32307 6a43d3bae0c1a33841302952 Noche y día
            19772 65cf6ab58145cb0008129ca8 Pluto TV Series criminales
            30370 5f984f4a09e92d0007d74647 Archivos Forenses
            28690 5f1acba0d1f6340007db8843 Los nuevos detectives
            20347 5f1acbed25948a0007ffbe65 Los archivos del FBI
            29747 64ddcbb14c5ed80008fad416 Crimen & Historia
            30744 64a3f200f238ce0008d47247 Pluto TV True Crime
            32734 6af41da8bef31762f36993bf Paola Minerva
            28691 612ce5214bb5790007ad3016 Pluto TV Paranormal
        """,
        "Comedy" to """
            29329 5f1abce155a03d0007718834 Pluto TV Comedia made in Spain
            28657 5f28009b150b2500077766b8 Vaya semanita
            32916 5f9853138d19af0007104a8d Pluto TV Series de Comedia
            31835 6a0c25d1c3b9403659196293 Terapia con Charlie
            30767 68de3db35fc0afe85de0b843 Comedia a lo bestia de Pluto TV
            28890 604f8125c6669b00077f7699 Wipeout
            31660 5f1abf5fafb5ee0007d4d0ca FailArmy
        """,
        "News" to """
            27489 67517fae5534bb0008187997 Actualidad 360
            27956 60d3583ef310610007fb02b1 Euronews
            32738 69f8b5e9c2b638404fe8f818 El último tema
        """,
        "Kids" to """
            31862 5f1aca0b4e448e00075e7c5e Bob Esponja
            27335 68d27949793c71d988ca624c Los Pitufos
            31946 6a0c25fe09705ebdf7e4599a Pippi Calzaslargas
            30027 68779a09c691b3f0964127c6 Heidi
            30039 63c69c87808b740007599fe1 Érase una vez...
            32263 6a31544f2c1c785c1138dbb1 Mr. Bean
            31857 5f1aab1d29b39600073e243f Pluto TV Kids
            31650 5f1aa9bcd8160700076d45d1 Pluto TV Junior
            31699 609e7e423e9173000706a681 Pluto TV Kids Classics
            31716 63eb944dc111bc0008fe7021 Pluto TV Teen
            30203 6523f672a6c38300088cb807 El Reino Infantil
            31170 61373f1a12dd9f00077dcd6f Las Tortugas Ninja
            29720 610c09219fc0430007a3fce6 Rugrats
            32709 6304f626d1a0ac00083a05c5 Los padrinos mágicos
            30079 62568a94ed1f380007b0211f Winx Club
            29999 68e8fe3bcba140ddfe903677 Monster High
            29736 688892172928933015abe479 Barbie & Friends
            27502 6888928eb52fb742416673d2 Mattel Junior
            19053 6181404ef48321000797bc41 iCarly
            32707 6511a5d8d1f20c000864b951 Victorious
            32708 6511a53f473a54000854e2ee Zoey 101
            32710 5f1aa7aab66c76000790ee7e Big Time Rush
            31947 69fc906b90dc413f536059a1 H2O & Friends
        """,
        "Documentary" to """
            19457 600ae6a78d801e0007117d21 Pluto TV Animales
            28337 60dd6b1da79e4d0007309455 Nature Time
            28680 61cd7b49543066000713b620 Pluto TV Historia
            29577 67517f923a61d40008c451f0 Historia y Vida
            30970 622f42b831233300078658cc Ciudadanos por el mundo
            28496 61922be835f3910007fc58f6 En el punto de mira
            32864 6ad9dde3e6621e77d3ec9527 Sobreviví
            32865 6ad9ddd83c78e938a8e73645 Urgencias médicas de Pluto TV
            29485 61b9edc4a4ca6100070bb407 Ice Pilots
            28670 654a35ce346f420008d5c36e Pluto TV Invasión Alien
            31808 69b3db5d61e8e298254c7108 Space Live
        """,
        "Entertainment" to """
            29489 60218baa464ef900073168c1 Empeños a lo bestia
            30754 6335a6b6e6f7a600076e589e Cazasubastas
            30777 60e45687313c5f0007bc8e94 El encantador de perros
            29276 65254e8d81f9420008342cee La fiebre del Jade
            29439 6554bd45aa9ffb00088e5589 COPS
            29312 68adc697116b783a33f99e6c Pluto TV Impacto
            32781 6aacfeef90639e3b19441c57 Chico de revista
            32780 6aacff312714ce519250beb1 Bienvenidos a la zona
            32782 6aacfebd67b298a0f0a96c14 Zona Rainpod
        """,
        "Reality" to """
            29066 68adc3fdd8f7693ae347a63a Los Gipsy Kings
            31143 69c51060ed1b1f1acb5092dc Alaska y Mario
            28895 6578836cdfed030008ce5bdb Sí quiero ese vestido
            28519 686cd84603ad75cfd132d672 America's Next Top Model
            31551 6130d8dc943001000708548d MTV Reality
            29506 5f1aadf373bed3000794d1d7 MTV Originals
            30019 62ac3d7dc23b400008ae5b5a MTV Jerseys
            31879 5f1ab3c7778230000735cf41 MTV Catfish TV Show
            31695 604f81a49ef73300070e554f MTV Teen Mom
            19455 5f98537a5a4341000733aefe MTV Embarazada a los 16
            31885 63eb9495a8b227000841bf64 MTV Vergüenza ajena
            31550 600169ec77e6f70008fa9cf0 MTV Ink Master
        """,
        "Cooking" to """
            30645 5f1acdaa8ba90f0007d5e760 Pluto TV Cocina
            32514 6a9fc2af17c0d8c7a37697d0 Cenando con Pablo
        """,
        "Lifestyle" to """
            31683 690dd10a37b131228d76d5b1 El Mueble
            29496 64db2e0835425100080f2f5a Pluto TV Diseño
        """,
        "Auto" to """
            29484 60d356a534f63f000850cdd7 Top Gear
            30732 697a33faf5c44526a1271d55 Top Gear: Celebrities
            28978 6080345ebb49b90007ce0baf Pluto TV Motor
            28949 65bd0f53dc10a40008e68b96 Pluto TV Gasolina
        """,
        "Music" to """
            32277 6a846c44496b635ad62aa13e That's 80s
            32279 6a846cb6840f7d654710df00 That's 90s00s
            32278 6a846ccd99e7db5e8a1d9b5f That's Rock
            29347 686cd8bb9d079f48dbbdfecb Metal Rocks
        """,
        "SciFi" to """
            32637 60d3574e97f10800078455de Doctor Who
            32842 650af01da1217e00091a90ce Doctor Who Christmas
            29366 5f6a38eaa5b68b0007a00e7a Pluto TV Sci-Fi
            19085 65ddec1ef7f0af0008be4b65 Pluto TV Series Sci-Fi
            28798 65dded9a0d456100081417ae Primeval
            32908 5f1acc3e061597000768d4ea Andrómeda
            32907 5f1acc91cc9e1b000711ff21 Mutante X
        """,
        "Animation" to """
            28700 608035b8d8705f0007260287 Pluto TV Anime
            30745 685a996c7c4f2ad40cb4f276 Dragon Ball
            28812 68e8fd7c3ede4398bc69af93 Dragon Ball Z
            30157 629a066860ef810008267b70 Detective Conan
            28704 680ba8992472a7200a183eb5 One Piece
            29030 680ba8c3a48b3ead0db701cc Los caballeros del Zodiaco
            32722 695fd9f0b7aaee65cc031463 Slam Dunk
            29695 632c6df43d2bc5000751f621 Inazuma Eleven
            30008 63eb96754e83e70008ab8941 Yu-Gi-Oh!
            29349 683457e5f59cc6a13212fce4 Lupin
            29394 628751bb7154a40007168843 South Park
            28873 63d7a8e5a9957100086bfc23 South Park Versión Original
        """,
        "Horror" to """
            28688 6267d4d1fb694f0007a6af0e Pluto TV Horror
            31358 65ce480a78df2200131c597b Pluto TV Psycho
            28666 65786888b228b7000843ad9a Pluto TV Zombies
            29610 66b0dfa1d512590008bfa7fd Pluto TV Gore & Slasher
        """,
        "Sports" to """
            31581 65f96cd34e01740008ef1c97 Realmadrid TV
            31760 6793ac47f5c74bff95d18a99 Barça 24H
            31436 660c29f80cd4630008f1547c FIFA+
            32526 6a43c8e19d516ba88f728627 Tennis Channel
            31653 696e02423b9ce349c90edef9 Rally TV
            31437 67921b873de7c8cf94233f52 UFC
            32020 6a6a02ae3ee9d966427e62c4 NFL Channel
            30004 69148c470155f9b136b5d856 Pluto TV Snooker 900
            28909 67164414e40c4a00087f450d MODUS Super Series Darts
            29374 6080381ab7c9ea00074ec64c World Poker Tour
        """
    ).mapValues { (_, text) ->
        text.trim().lines().map { line -> line.trim().split(" ", limit = 3).let { Entry(it[0], it[1], it[2]) } }
    }

    /** El lugar de cada canal dentro de su categoría: el de la lista de arriba. */
    private val order = catalogue.values.flatten().withIndex().associate { (i, e) -> e.name to i }

    /** Pone los canales de Pluto en su categoría y añade los que faltan. */
    fun addTo(channels: List<Channel>): List<Channel> {
        val rest = channels.toMutableList()
        val keys = channels.filter { it.region == null }.groupBy { key(it.name) } // una sola vez, y no en cada vuelta
        val ours = catalogue.flatMap { (group, entries) ->
            entries.map { e ->
                val page = Stream(PAGE + e.number + "/", web = true)
                val same = rest.firstOrNull { ch -> ch.streams.any { e.id in it.url } }
                    ?: keys[key(e.name)]?.firstOrNull { it in rest }
                if (same == null) Channel(e.name, "Pluto${e.number}.es", "$LOGOS${e.id}/colorLogoPNG.png", listOf(group), listOf(page))
                else {
                    rest.remove(same)
                    same.copy(name = e.name, groups = listOf(group), streams = same.streams + page)
                }
            }
        }
        return rest + ours
    }

    /** Dentro de una categoría, primero los demás canales y detrás los de Pluto, en el orden de aquí. */
    fun arrange(channels: List<Channel>) = channels.sortedBy { order[it.name] ?: -1 }

    /** «Curro Jimenez» y «Curro Jiménez», o «FIFA+ Spain» y «FIFA+», son el mismo. */
    private fun key(name: String) = Normalizer.normalize(name.replace(suffix, "").lowercase(), Normalizer.Form.NFD)
        .filter { it in 'a'..'z' || it in '0'..'9' || it == '+' }

    private val suffix = Regex(""" (ES|Spain)$""")
}
