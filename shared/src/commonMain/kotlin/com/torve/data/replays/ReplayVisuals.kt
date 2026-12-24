package com.torve.data.replays

private const val CARS = 1
private const val BIKES = 2
private const val BOTH = CARS or BIKES
data class ReplayCircuit(val country: String, val name: String, val outline: String, val series: Int, val aliases: String)
private val replayCircuits = listOf(
    ReplayCircuit("Great Britain", "Silverstone Circuit", "replay_track_gb_1948", BOTH, "silverstone|british|great britain"),
    ReplayCircuit("Italy", "Monza", "replay_track_it_1922", CARS, "monza|italian|italy"),
    ReplayCircuit("Japan", "Suzuka Circuit", "replay_track_jp_1962", CARS, "suzuka|japanese|japan"),
    ReplayCircuit("Qatar", "Lusail Circuit", "replay_track_qa_2004", BOTH, "lusail|losail|qatar"),
    ReplayCircuit("Italy", "Mugello Circuit", "replay_track_it_1914", BIKES, "mugello|italian|italy"),
    ReplayCircuit("Malaysia", "Sepang Circuit", "replay_track_my_1999", BIKES, "sepang|malaysian|malaysia"),
    ReplayCircuit("Australia", "Albert Park", "replay_track_au_1953", CARS, "melbourne|albert park|australian|australia"),
    ReplayCircuit("Bahrain", "Sakhir", "replay_track_bh_2002", CARS, "bahrain|sakhir"),
    ReplayCircuit("China", "Shanghai", "replay_track_cn_2004", CARS, "shanghai|chinese|china"),
    ReplayCircuit("Spain", "Barcelona-Catalunya", "replay_track_es_1991", BOTH, "barcelona|catalunya|catalan"),
    ReplayCircuit("Monaco", "Monte Carlo", "replay_track_mc_1929", CARS, "monaco|monte carlo"),
    ReplayCircuit("Canada", "Gilles Villeneuve", "replay_track_ca_1978", CARS, "montreal|canada|canadian"),
    ReplayCircuit("Austria", "Red Bull Ring", "replay_track_at_1969", BOTH, "spielberg|austrian|austria"),
    ReplayCircuit("Hungary", "Hungaroring", "replay_track_hu_1986", CARS, "hungaroring|hungarian|hungary"),
    ReplayCircuit("Belgium", "Spa-Francorchamps", "replay_track_be_1925", CARS, "spa-francorchamps|belgian|belgium"),
    ReplayCircuit("Singapore", "Marina Bay", "replay_track_sg_2008", CARS, "singapore|marina bay"),
    ReplayCircuit("United States", "Circuit of the Americas", "replay_track_us_2012", BOTH, "austin|americas|united states|cota"),
    ReplayCircuit("Mexico", "Hermanos Rodríguez", "replay_track_mx_1962", CARS, "mexican|mexico"),
    ReplayCircuit("Brazil", "Interlagos", "replay_track_br_1940", CARS, "são paulo|sao paulo|interlagos|brazil|brazilian"),
    ReplayCircuit("UAE", "Yas Marina", "replay_track_ae_2009", CARS, "abu dhabi|yas marina"),
    ReplayCircuit("Italy", "Imola", "replay_track_it_1953", CARS, "imola|emilia romagna"),
    ReplayCircuit("Portugal", "Portimão", "replay_track_pt_2008", BOTH, "portimao|portimão|algarve|portuguese"),
    ReplayCircuit("Netherlands", "Zandvoort", "replay_track_nl_1948", CARS, "zandvoort|dutch|netherlands"),
    ReplayCircuit("Saudi Arabia", "Jeddah", "replay_track_sa_2021", CARS, "jeddah|saudi arabian|saudi arabia"),
    ReplayCircuit("United States", "Miami", "replay_track_us_2022", CARS, "miami"),
    ReplayCircuit("Azerbaijan", "Baku", "replay_track_az_2016", CARS, "baku|azerbaijan"),
    ReplayCircuit("United States", "Las Vegas", "replay_track_us_2023", CARS, "las vegas"),
    ReplayCircuit("Spain", "Madrid", "replay_track_es_2026", CARS, "madrid"),
)

class ReplayFight internal constructor(internal val athletes: List<Pair<String, String?>>) {
    val names = athletes.map { it.first }
    val pictures = athletes.map { it.second.orEmpty() }
}

/** A date alone cannot identify a main event. Only use the numbered card
 * when the title does not name a different bout or a preliminary segment. */
object ReplayVisuals {
    private val nonWords = Regex("""[^\p{L}\d]+""")
    private val fightPrefix = Regex("""(?i)^(?:PFL|UFC|Bellator|Fight Night|Main Card|Main Event|BKFC|ONE Fight Night)\b[^:]{0,40}:\s*""")
    private val prelims = Regex("""(?i)\b(?:early|prelims?|preliminary|undercard|weigh.in)\b""")

    fun circuit(event: ReplayEvent): ReplayCircuit? {
        val series = when (ReplayPresentation.competition(event)) {
            "Formula 1", "Formula 2" -> CARS
            "MotoGP" -> BIKES
            else -> return null
        }
        val text = " " + (event.title + " " + event.competition).lowercase().replace(nonWords, " ") + " "
        return replayCircuits.singleOrNull { circuit ->
            (circuit.series and series) != 0 && circuit.aliases.split('|').any {
                text.contains(" " + it.replace('-', ' ') + " ")
            }
        }
    }

    fun fight(event: ReplayEvent, bout: String?): ReplayFight? {
        val sport = ReplayPresentation.sport(event)
        if (sport != "Boxing" && sport != "MMA" && sport != "Kickboxing") return null
        val title = ReplayPresentation.title(event, bout)
        val card = ReplayPresentation.eventNumber(event)
        val roster = cards[card]
        val names = title.replace(fightPrefix, "").split(" vs ")
        if (names.size != 2) {
            if (!bout.isNullOrBlank() || prelims.containsMatchIn(event.title)) return null
            return if (roster != null) ReplayFight(roster.take(2)) else UfcPortraits.headline(card)
        }
        if (roster != null) {
            val matched = names.map { name -> roster.singleOrNull { (full, _) ->
                full.equals(name, true) || full.endsWith(" " + name, true)
            } }
            if (matched.filterNotNull().distinct().size == 2) return ReplayFight(matched.filterNotNull())
        }
        if (sport == "Kickboxing") return ReplayFight(names.map { it to null })
        if (sport == "Boxing") return ReplayFight(names.map { it to boxers[it.lowercase()] })
        val athletes = if (names.map { it.lowercase() } == listOf("lapilus", "mckee") &&
            event.title.contains("PFL Lyon", true)) listOf("Taylor Lapilus", "Mitch McKee") else names
        return UfcPortraits.resolve(athletes, mma)
    }
}

// Fighter profile cutouts only. No event images or fight results.
private val cards by lazy {
    mapOf(
        "GLORY Collision 10" to listOf(
            "Mory Kromah" to "https://glory.pinkyellow.network/assets/kromah-profile-stats-champion.png",
            "Antonio Plazibat" to "https://glory.pinkyellow.network/assets/fighters/antonio-plazibat/plazibat-stats.png",
        ),
        "ONE Fight Night 50" to listOf(
            "Ricardo Bravo" to "https://cdn.onefc.com/wp-content/uploads/2025/06/Ricardo_Bravo-Avatar-500x345-1.png",
            "Bampara Kouyate" to "https://cdn.onefc.com/wp-content/uploads/2023/10/Bampara_Kouyate-avatar-500x345-1.png",
            "Diogo Reis" to "https://cdn.onefc.com/wp-content/uploads/2025/03/Diogo_Reis-Avatar-500x345-1.png",
            "Bebeto Oliveira" to "https://cdn.onefc.com/wp-content/uploads/2024/09/Bebeto_Oliveira-avatar-500x345-1.png",
            "Suablack Tor Pran49" to "https://cdn.onefc.com/wp-content/uploads/2023/06/Suablack-500x345-1.png",
            "Jordan Estupinan" to "https://cdn.onefc.com/wp-content/uploads/2025/01/Jordan_Estupinan-Avatar-500x345-1.png",
            "Antonio Cesar" to "https://cdn.onefc.com/wp-content/uploads/2026/07/Antonio_Cesar-Avatar-500x345-1.png",
            "Viet Anh Do" to "https://cdn.onefc.com/wp-content/uploads/2025/11/Viet_Anh_Do-avatar-500x345-1.png",
            "Ok Rae Yoon" to "https://cdn.onefc.com/wp-content/uploads/2021/04/Ok_Rae_Yoon-Avatar-500x345-2.png",
            "Enzo Sanchez" to "https://cdn.onefc.com/wp-content/uploads/2026/12/Enzo_Sanchez-Avatar-500x345-1.png",
            "Kana" to "https://cdn.onefc.com/wp-content/uploads/2024/11/Kana-avatar-500x345-1.png",
            "Yu Yau Pui" to "https://cdn.onefc.com/wp-content/uploads/2024/03/Yu_Yau_Pui-avatar-500x345-1.png",
            "Pedro Dantas" to "https://cdn.onefc.com/wp-content/uploads/2025/06/Pedro_Dantas-avatar-500x345-3.png",
            "Adlan Umarov" to "https://cdn.onefc.com/wp-content/uploads/2026/10/Adlan_Umarov-Avatar-500x345-1.png",
            "Ferrari Fairtex" to "https://cdn.onefc.com/wp-content/uploads/2022/09/Ferrari-Fairtex-Avatar-500x345-2.png",
            "Denis Souza Jr" to "https://cdn.onefc.com/wp-content/uploads/2026/05/Denis_Souza_Jr-Avatar-500x345-1.png",
        ),
        "BKFC 97" to listOf(
            "Bryce Henry" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1750959539/o/BRYCE_HENRY_400x533.png?1750959539",
            "Clay Collard" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1785514191/o/CLAY_COLLARD_AVATAR_400x533.png?1785514191",
            "Gorjan Slaveski" to "https://static-media.gigcasters.com/images/gm4h/1793919972-1-84d4951f_GOGO_SLAVESKI_AVATAR_400x533.png",
            "Joe Elmore" to "https://static-media.gigcasters.com/images/gm4h/1793919966-1-13c30bf9_JOE_ELMORE_AVATAR_400x533.png",
            "Jessica Eye" to "https://static-media.gigcasters.com/images/gm4h/1793918717-1-8567a8f6_JESSICA_EYE_AVATAR_400x533.png",
            "Sophia Landi" to "https://static-media.gigcasters.com/images/gm4h/1796767436-1-36d8f89a_SOFIA_LANDI_AVATAR_400x533.png",
            "Howard Davis" to "https://static-media.gigcasters.com/images/gm4h/1793919971-1-2128210d_HOWARD_DAVIS_AVATAR_400x533.png",
            "Elvin Brito" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1751491631/o/ELVIN_BRITO_AVATAR_400x533.png?1751491631",
            "Francesco Ricchi" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1745429675/o/FRANCESCO_RICCHI_400x533.png?1745429675",
            "Zeb Vincent" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1745240539/o/ZEB_VINCENT_400x533.png?1745240539",
            "Brandon Alfano" to "https://static-media.gigcasters.com/images/gm4h/1793919791-1-a94b1409_BRANDON_ALFANO_AVATAR_400x533.png",
            "Alex Davis" to "https://static-media.gigcasters.com/images/gm4h/1793919792-1-715b1caf_ALEX_DAVIS_AVATAR_400x533.png",
            "Murat Kazgan" to "https://static-media.gigcasters.com/images/gm4h/1793919969-1-b78c5e8a_MURAT_KAZGAN_AVATAR_400x533.png",
            "Israel Rodriguez" to "https://static-media.gigcasters.com/images/gm4h/1793919970-1-62c906c5_ISRAEL_RODRIGUEZ_AVATAR_400x533.png",
            "Leo Acanda" to "https://static-media.gigcasters.com/images/gm4h/1793919968-1-3085c2c6_LEO_ACANDA_AVATAR_400x533.png",
            "Justi Walters" to "https://static-media.gigcasters.com/images/gm4h/1793919967-1-ec21f8c5_JUSTIN_WALTERS_AVATAR_400x533.png",
            "Lazar Stojadinovic" to "https://static-media.gigcasters.com/images/gm4h/1796937574-1-9db1e883_LAZAR_STOJANDINOVIC_AVATAR_400x533.png",
            "Rey Trujillo" to "https://static-media.gigcasters.com/images/gm4h/1796937573-1-a959b08a_REY_TRUJILLO_AVATAR_400x533.png",
            "Romain Courier" to "https://static-media.gigcasters.com/images/gm4h/1796670435-1-8716d491_ROMAIN_COURCIER_AVATAR_400x533.png",
            "Alex Castro" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1744597296/o/1744597296119_67d35a07272b6a0321b50972_CASTRO_AVATAR_400x533_compressed.png?1744597296",
            "Billy Gonzalez" to "https://static-media.gigcasters.com/images/gm4h/1796669867-1-118e2a32_BILLY_GONZALEZ_AVATAR_400x533.png",
            "Angelo Colon" to "https://static-media.gigcasters.com/images/gm4h/1796669868-1-ed6c1ea0_ANGELO_COLON_AVATAR_400x533.png",
            "Rudoleh Cameron" to "https://static-media.gigcasters.com/images/gm4h/1796669866-1-aa043259_RUDOLEH_CAMERON_AVATAR_400x533.png",
            "Carlo Ricci" to "https://bkfc-cdn.gigcasters.com/a/881f5d0d-02d9-493b-b7ba-bced0210f9d9/39d1e984-6f40-4d73-a661-ad11c69477db/1780332261/o/CARLO_RICCI_AVATAR_400x533.png?1780332261",
        ),
    )
}

private val boxers by lazy {
    mapOf(
        "tim tszyu" to "https://content.premierboxingchampions.com/images/070fb217b58e75374532e8f91a6964a5a7787bbd-896x504/360x203-r1-0-894-504-crop.webp",
        "erislandy lara" to "https://content.premierboxingchampions.com/images/dfc86838a10b0d70da6183a0331c3cf0a9774b7e-896x504/360x203-r1-0-894-504-crop.webp",
        "abraham nova" to "https://images.ctfassets.net/lg76kxmf55ue/2yqikdvEmCqNApYFS3MLUU/053d03eec5ed4ff3ac0e8712ef9bde50/Abraham-Nova.png?w=600&fm=webp",
        "adriana dos santos araujo" to "https://images.ctfassets.net/lg76kxmf55ue/5coy7JY0UKGDPaRcZeGfaO/9211452b22d102c5037d9411b0b4587f/adriana_dos_santos_araujo.png?w=600&fm=webp",
        "alexandro santiago" to "https://images.ctfassets.net/lg76kxmf55ue/0DzntayR5D2NlJfxKodRm/736a7954c8e1213ba44422603e79bb10/AlexandroSantiago.png?w=600&fm=webp",
        "alycia baumgardner" to "https://images.ctfassets.net/lg76kxmf55ue/1jPaB1eOV15qNcHQYODMsT/966341930edb4265c43590ab67d58822/Alycia-Baumgardner.png?w=600&fm=webp",
        "amanda serrano" to "https://images.ctfassets.net/lg76kxmf55ue/5vWtqLf3PWGZkMRpzATQPg/275f2b994f50404def62db5a03598409/Amanda-Serrano.png?w=600&fm=webp",
        "andrew moloney" to "https://images.ctfassets.net/lg76kxmf55ue/5XaYZPlyQ3YtY1TmQnT5O/9659206a7b00a447a67ab01d3fcbc801/AndrewMoloney.png?w=600&fm=webp",
        "lewis crocker" to "https://www.matchroomboxing.com/app/uploads/2025/07/Adobe-Express-file-2.png",
        "owen cooper" to "https://queensberry.co.uk/cdn/shop/files/Owen_Cooper_b70c7ebe-e0d3-46ff-b9f4-51538c5ae392.png?v=1732196330&width=480",
        "anthony cacace" to "https://queensberry.co.uk/cdn/shop/files/Anthony_Cacace_1_21eb235f-9e60-42d8-8c95-d8fd274e1cc4.png?v=1757674583&width=480",
        "anthony joshua" to "https://images.ctfassets.net/lg76kxmf55ue/16liNrJi96IdMKEid40Vyc/962a5123300ecbeef3bbd91c1a589cab/Anthony-Joshua.png?w=600&fm=webp",
        "anthony yarde" to "https://images.ctfassets.net/lg76kxmf55ue/7qTCswHNGwheq83q9IIZaA/0e19e39dc2685ab0822e28a9866befad/AnthonyYarde.png?w=600&fm=webp",
        "antonio vargas" to "https://images.ctfassets.net/lg76kxmf55ue/1hRlDQ8x6moD8D4zYNdBir/4a10f901b4ef5ba6db097dc6365cd588/AntonioVargas.png?w=600&fm=webp",
        "arely mucino" to "https://images.ctfassets.net/lg76kxmf55ue/nxisv0INHYl9dZZ6Zyg8M/90f3cb064abe4e6bad4dbeb21a0de750/Arely-Mucino.png?w=600&fm=webp",
        "argi cortes" to "https://images.ctfassets.net/lg76kxmf55ue/28aQypg13HKGJElTCsaKru/994f449f8605ccc1ecb6436df8d49ed2/ArgiCortes.png?w=600&fm=webp",
        "artur beterbiev" to "https://images.ctfassets.net/lg76kxmf55ue/4lpHd4gjUkeA2MEDtWvJQB/5257911537e0af16f8e55e88a48e7a41/ArturBeterbiev.png?w=600&fm=webp",
        "brian norman" to "https://images.ctfassets.net/lg76kxmf55ue/1F59RPptNnSgaWWa3jdIH4/081136af0fcd00e422abb556fe02bb50/BrianNorman.png?w=600&fm=webp",
        "caleb plant" to "https://images.ctfassets.net/lg76kxmf55ue/1PatCQBUyJbStLlPtGZaNc/1a716a6b19eeb36e9b717b81d71996aa/CalebPlant.png?w=600&fm=webp",
        "callum smith" to "https://images.ctfassets.net/lg76kxmf55ue/17VKjqT1OVsTkGCSd2RAKv/d86c8785bb160469cbaec175448f40e5/CallumSmith.png?w=600&fm=webp",
        "carlos cuadras" to "https://images.ctfassets.net/lg76kxmf55ue/TljLt6nYlz9ubSx0is0gU/7535d755f990091bc3096db720a3b561/CarlosCuadras.png?w=600&fm=webp",
        "caroline dubois" to "https://images.ctfassets.net/lg76kxmf55ue/7bkacKV03cG2QSJegtOeHg/2c13615c6d190ff778f780c393c6e25c/Caroline-Dubois.png?w=600&fm=webp",
        "chantelle cameron" to "https://images.ctfassets.net/lg76kxmf55ue/1RZ5aUismJigZQeFt0yn27/f362a12ce1df040bcfa714ea6dee7044/082926-MP-FIGHTNIGHT-232-Photoroom__1_.png?w=600&fm=webp",
        "cherneka johnson" to "https://images.ctfassets.net/lg76kxmf55ue/59eaBe5N4WEvcgjrXbUK1x/a86bf5d4db9240107b4828a188ea7725/Cherneka-Johnson.png?w=600&fm=webp",
        "claressa shields" to "https://images.ctfassets.net/lg76kxmf55ue/3gJ4jyBsECuCFUxOX8t8gy/fa0f1fc981f25c40666865f45dd73830/Claressa-Shields.png?w=600&fm=webp",
        "daniel dubois" to "https://images.ctfassets.net/lg76kxmf55ue/5UCzIFTE59SMaBU9CWvDNF/02cf5fdad13d54f16357d1ba47128238/DanielDubois.png?w=600&fm=webp",
        "daniela asenjo" to "https://images.ctfassets.net/lg76kxmf55ue/48qQOx7Gdi2Tgsq7OeObBA/c3867f52cd13e0099b732d58f7a5deca/daniela_asenjo.png?w=600&fm=webp",
        "danielle perkins" to "https://images.ctfassets.net/lg76kxmf55ue/4IrZrXSAbKuZVYbDYq63Zb/8019b45a4a091c7108871f57bfbfe38d/danielle_perkins.png?w=600&fm=webp",
        "david benavidez" to "https://images.ctfassets.net/lg76kxmf55ue/4xbJUMPsWOhUzNC6eLkFEA/67c592d96617959a59ca1cfdf86919e5/DavidBenavidez.png?w=600&fm=webp",
        "david morrell" to "https://images.ctfassets.net/lg76kxmf55ue/1YtTcCBZ6eu071TdOOzhvr/5ccaa32a1905c0f546e1f59888a42088/David-Morrell.png?w=600&fm=webp",
        "devin haney" to "https://images.ctfassets.net/lg76kxmf55ue/7caBErOewefyw3ZptQnKAO/19991c68f86c02bd165942359afbfccc/DevinHaney.png?w=600&fm=webp",
        "dina thorslund" to "https://images.ctfassets.net/lg76kxmf55ue/5eVOGXdEh698SxmfJBUMev/d3f60969b69a8bd1c0975ad79128b72e/Dina-Thorslund.png?w=600&fm=webp",
        "dmitry bivol" to "https://images.ctfassets.net/lg76kxmf55ue/1YaqEGEXERxAY4tphkRwXe/d15094990525e76db881179f08b4e19f/DmitryBivol.png?w=600&fm=webp",
        "eduardo hernandez" to "https://images.ctfassets.net/lg76kxmf55ue/t030m8cCPYFagDrc4iqpe/48e11d8ee7b60f8b38de61134f6bfc89/EduardoHernandez.png?w=600&fm=webp",
        "eimantas stanionis" to "https://images.ctfassets.net/lg76kxmf55ue/4AwoRupB4PQUrfp1NaTYYn/60d68c4b7ad458e002ef283d50b799e1/EimantasStanionis.png?w=600&fm=webp",
        "ellie scotney" to "https://images.ctfassets.net/lg76kxmf55ue/497i4BufcL95VF1pgCL1cp/511f18d426221ab630803980ceba4b4b/Ellie-Scotney.png?w=600&fm=webp",
        "ema kozin" to "https://images.ctfassets.net/lg76kxmf55ue/4JW3GT8zpFHUprz1D1VMFY/b66ac82eb9e90e6fe718caf54b1a4949/ema_kozin.png?w=600&fm=webp",
        "erika cruz hernandez" to "https://images.ctfassets.net/lg76kxmf55ue/5I9F9WJ8i8SOVuGPpkSHrz/89c9e5cb1175c24b902c0a27c5b07af9/Erika-Cruz-Hernandez.png?w=600&fm=webp",
        "fernando martinez" to "https://images.ctfassets.net/lg76kxmf55ue/5fYTrrd89CAUNQAIkSF6Eh/042bc36c7609c069214972bb9ac1294d/FernandoDanielMartinez.png?w=600&fm=webp",
        "gabriela alaniz" to "https://images.ctfassets.net/lg76kxmf55ue/6UOZpvmpsvnREDON5rHs2l/aabf8d6169dadc16063df4ffc8a0915c/Gabriela-Celeste-Alaniz.png?w=600&fm=webp",
        "gabriela fundora" to "https://images.ctfassets.net/lg76kxmf55ue/1l1CJxxbVDRMQwBwncYsIk/f87720c034b4bfbd1f241fe7a0936ae5/Gabriela-Fundora.png?w=600&fm=webp",
        "gilberto ramirez" to "https://images.ctfassets.net/lg76kxmf55ue/3L0wUCCpwQuUXgQUyrBmg0/22e777a8b299e4859da9e7f49e7293e8/GilbertoRamirez.png?w=600&fm=webp",
        "israel gonzalez" to "https://images.ctfassets.net/lg76kxmf55ue/79qCOHqWfdXDOvKSPnqgKY/d18739624734d34c3946be8d8c27be31/IsraelGonzalez.png?w=600&fm=webp",
        "jaron ennis" to "https://images.ctfassets.net/lg76kxmf55ue/2lbZanOI0ZnAOPurqMlTXC/02a5181b9707c1bb56029db353b4d126/JaronEnnis.png?w=600&fm=webp",
        "jasmina zapotoczna" to "https://images.ctfassets.net/lg76kxmf55ue/3Ero8vhQVHdAX0R1NGhcHC/c51828359215eff522c3d8758c2525e6/Jasmina-Zapotoczna.png?w=600&fm=webp",
        "jennifer miranda" to "https://images.ctfassets.net/lg76kxmf55ue/40PHRU4pXLo5Prg0c2J54y/2bb4daa830f1e56a3466a01ce542b8dd/Jennifer-Miranda.png?w=600&fm=webp",
        "jesse rodriguez" to "https://images.ctfassets.net/lg76kxmf55ue/3HdsSOJy1d7GU3td8EvV1w/d6173ae84aa8ba12e12038c5e5af3cf1/JesseRodriguez.png?w=600&fm=webp",
        "jessica mccaskill" to "https://images.ctfassets.net/lg76kxmf55ue/1Z0NRcQYGYoK1Is5QnhOGC/6650cc51da26391af561108df316bb39/jessica_mccaskill.png?w=600&fm=webp",
        "jose ramirez" to "https://images.ctfassets.net/lg76kxmf55ue/2WDnnwU8olr1Sg5dmhEy50/d4573b4548c83f5cd2f4188e78ef95e1/JoseCarlosRamirez.png?w=600&fm=webp",
        "josh padley" to "https://images.ctfassets.net/lg76kxmf55ue/3UUdmGKxIHLkdptQQqP8fX/9f49f6ff831c4b1134f7714b871ae7fa/JoshPadley.png?w=600&fm=webp",
        "juan francisco estrada" to "https://images.ctfassets.net/lg76kxmf55ue/681uavNzSQdkvhF1URwl0e/8f4f518f37871afc0f74f2ccf7473f30/JuanFranciscoEstrada.png?w=600&fm=webp",
        "junto nakatani" to "https://images.ctfassets.net/lg76kxmf55ue/3RlBVTYMHnyqDQUM8jqGFH/041dd401e4c6e996c94bca91cc62b0d5/JuntoNakatani.png?w=600&fm=webp",
        "karen chukhadzhian" to "https://images.ctfassets.net/lg76kxmf55ue/2GGdZuXEmDmhtndXeVpFtM/9a791c2a743864a2a1ee7b4802370086/KarenChukhadzhian.png?w=600&fm=webp",
        "katie taylor" to "https://images.ctfassets.net/lg76kxmf55ue/2OhDndZ8CbuEG4RGPyoEF9/121a1e5bcc5fd393f5ee08ba594db32b/Katie-Taylor.png?w=600&fm=webp",
        "kaye scott" to "https://images.ctfassets.net/lg76kxmf55ue/1qqUSTh2q5GCYRJMNXwH1C/283f153f6b9457f8cd40bccb92b1cdb6/Kaye-Scott.png?w=600&fm=webp",
        "lani daniels" to "https://images.ctfassets.net/lg76kxmf55ue/r2K0rkGaLuvZh4QUfiHnz/e8b6f413d638abf8b3b3e3f66e76e7bd/Lani-Daniels.png?w=600&fm=webp",
        "lauren price" to "https://images.ctfassets.net/lg76kxmf55ue/3B4AdvRKCwYzDqeEasqyOQ/66c63354ae2c702224d67ff3cb5b6b29/Lauren-Price.png?w=600&fm=webp",
        "leila beaudoin" to "https://images.ctfassets.net/lg76kxmf55ue/4hzRLhiOm2Pw8HIEF7PncA/9c936ae8ac7988a29d75112083c70205/Leila-Beaudoin.png?w=600&fm=webp",
        "liam paro" to "https://images.ctfassets.net/lg76kxmf55ue/3tGZ44oX7PYPSBHCMQdDBG/2c4910be67675244ff80fb603fdafdac/LiamParo.png?w=600&fm=webp",
        "lolita muzeya" to "https://images.ctfassets.net/lg76kxmf55ue/1ZD2VXf6Hg2kgL43zkNMgf/a469eb27996843e0c87fec2c21b5011f/lolita_muzeya.png?w=600&fm=webp",
        "luis nery" to "https://images.ctfassets.net/lg76kxmf55ue/TwIEkNZuuZ8qvh3Eyil3x/e3eaa709a450c5f5c76a9272702f51fc/LuisNery.png?w=600&fm=webp",
        "lyndon arthur" to "https://images.ctfassets.net/lg76kxmf55ue/1Be6VGZ9tLOP6Wto2CEIoh/1d15a211a3ae9afe7143af596f9d783b/image-1.png?w=600&fm=webp",
        "malik zinad" to "https://images.ctfassets.net/lg76kxmf55ue/5fhwrmyjFghlAVgBQGgKH4/65e263dd612fe2cbf6b08741867b2173/MalikZinad.png?w=600&fm=webp",
        "marilyn badillo" to "https://images.ctfassets.net/lg76kxmf55ue/61ZUUuCgruW8g6WABuugq2/9ae54c4b3da3404653e4d008f0260254/Marilyn-Badillo.png?w=600&fm=webp",
        "marlon tapales" to "https://images.ctfassets.net/lg76kxmf55ue/2gGz0OQ35mgvIiahesihd4/bec1a1a268a573279db2e36626ba41be/MarlonTapales.png?w=600&fm=webp",
        "mary spencer" to "https://images.ctfassets.net/lg76kxmf55ue/8gXYZbgTdvGjKVMei7i1f/242256335b78945cbd1e61a001d2f328/Mary-Spencer.png?w=600&fm=webp",
        "mayelli flores" to "https://images.ctfassets.net/lg76kxmf55ue/v7qEqDSVBl575X98UqTVC/f43c0c448f1e2ebedaef55744eaa62e8/mayelli_flores_rosquero.png?w=600&fm=webp",
        "mea motu" to "https://images.ctfassets.net/lg76kxmf55ue/1DuTbeZWnHls27BtajiiBh/0fe79868e379b7563f87b3f845b288b3/Mea-Motu.png?w=600&fm=webp",
        "michaela kotaskova" to "https://images.ctfassets.net/lg76kxmf55ue/2IflPRXbriiBxn4bDgV0Ex/cc7552be4a1f495e3cf3f72a7c953338/Michaela-Kotaskova.png?w=600&fm=webp",
        "michal cieslak" to "https://images.ctfassets.net/lg76kxmf55ue/6cpEeSXg2cQf7A1KAYtFP2/0592e794aba00abbb5b2a05832f627b1/MichalCieslak.png?w=600&fm=webp",
        "mikaela mayer" to "https://images.ctfassets.net/lg76kxmf55ue/4sH5z2qYoBgtszgBWLGt1f/c45532adf1c7066747ea8f325a6a6dbe/Mikaela-Mayer.png?w=600&fm=webp",
        "miranda reyes" to "https://images.ctfassets.net/lg76kxmf55ue/5ALfr1o9gXcidOS3Br1m7s/e07b3368dfd6344e5ded875c78b95fd7/053026-CN-FIGHTNIGHT-0750__1_-Photoroom.png?w=600&fm=webp",
        "miriam gutierrez" to "https://images.ctfassets.net/lg76kxmf55ue/4Wc0W4LeY67UXaXL8zraWh/82f1d5b00d91973fef95f1ca30bcc5ae/miriam_gutierrez.png?w=600&fm=webp",
        "murodjon akhmadaliev" to "https://images.ctfassets.net/lg76kxmf55ue/nCcr02HO9qihBbSRCgkKe/5526ab9ac3e2e70045f061285f16a029/MurodjonAkhmadaliev.png?w=600&fm=webp",
        "naoya inoue" to "https://images.ctfassets.net/lg76kxmf55ue/1NM9x5mrilLYszn7LO7IEw/ed5f6b8087bb4784f252558b57aa266b/NaoyaInoue.png?w=600&fm=webp",
        "natasha jonas" to "https://images.ctfassets.net/lg76kxmf55ue/6Y6UaIq0mOOvYhIjFRlu5g/ccb60fa983f5bc33b41df21e68da6b0c/Natasha-Jonas.png?w=600&fm=webp",
        "nick ball" to "https://queensberry.co.uk/cdn/shop/files/Nick_Ball_2_a5add94d-7c66-4718-894c-ce9bf6f549d8.png?v=1757674358&width=480",
        "nonito donaire" to "https://images.ctfassets.net/lg76kxmf55ue/6KCmmbaIpNxgrJ5y9sbrV3/b8d8106c108e9e409b367be24bc3c00e/NonitoDonaire.png?w=600&fm=webp",
        "oleksandr gvozdyk" to "https://images.ctfassets.net/lg76kxmf55ue/uCOhrcAKtkAOBV9NLIpxM/ce698b9858d2d4cb4bcbcd69800a147b/OleksandrGvozdyk.png?w=600&fm=webp",
        "oleksandr usyk" to "https://images.ctfassets.net/lg76kxmf55ue/1q7ytA4ikQAgNFeyU6CkVB/b3f7fe36e90ac4f5429cb6cb2d6c025c/OleksandrUsyk.png?w=600&fm=webp",
        "pedro guevara" to "https://images.ctfassets.net/lg76kxmf55ue/ALxCYUfTUUONR1CVeAYY1/36c30a4cb7e0a45b63eda110229096f4/PedroGuevara.png?w=600&fm=webp",
        "phumelela cafu" to "https://images.ctfassets.net/lg76kxmf55ue/3oLThNXIUP7lRlu6BxVw0j/d15da9c0c06003dbc4a229f6c980ddcc/PhumelelaCafu.png?w=600&fm=webp",
        "ramon cardenas" to "https://images.ctfassets.net/lg76kxmf55ue/5gLZcWhPgwi1SpyYNkKcyo/6ed603e348d4e9ef21ff0ef904abead3/RamonCardenas.png?w=600&fm=webp",
        "raymond ford" to "https://images.ctfassets.net/lg76kxmf55ue/3iUTAK58rmMHoMPHDQs5Gi/65325fa65736bb6dc4b92afde7a81f26/RaymondFord.png?w=600&fm=webp",
        "regis prograis" to "https://images.ctfassets.net/lg76kxmf55ue/ts73805zNK2WwK7JM4oKl/fef7fd0288cb9dda52fd0c0306d0a871/RegisPrograis.png?w=600&fm=webp",
        "reina tellez" to "https://images.ctfassets.net/lg76kxmf55ue/1v4dLEZDKbNwxdDnaBalUA/7d25b075dc3349bb6e69049ddef3e8ad/reina_tellez.png?w=600&fm=webp",
        "robson conceicao" to "https://images.ctfassets.net/lg76kxmf55ue/1Enczsrh8Cg6Jpt8oomlr2/8207046c4bc438f8c003983ec20e55ea/RobsonConceicao.png?w=600&fm=webp",
        "ryan garcia" to "https://images.ctfassets.net/lg76kxmf55ue/G6dpntnvuHD3PhOm7jMGz/519a29f093b04e4f47dbe3edbbd5cb1b/RyanGarcia.png?w=600&fm=webp",
        "ryosuke nishida" to "https://images.ctfassets.net/lg76kxmf55ue/X9UxPQ2dIlRvlMDaMTmjb/a72c6d730d4b6de75653eb7bec546daa/RyosukeNishida.png?w=600&fm=webp",
        "sarah mahfoud" to "https://images.ctfassets.net/lg76kxmf55ue/1HB7QVuk1PIaZ9wGOWCgoJ/84e958c34cb03700a1a78b098f5fcbdd/Sarah-Mahfoud.png?w=600&fm=webp",
        "savannah marshall" to "https://images.ctfassets.net/lg76kxmf55ue/16UVBXa4knNc3yubt3CgpW/a5f06332f6aabb653cdd9d45b700e173/Savannah-Marshall.png?w=600&fm=webp",
        "sebastian hernandez" to "https://images.ctfassets.net/lg76kxmf55ue/5sBxFOxowqTPeWbmuS1s0Z/47918c0ca5054718cf9bc9ce531434d0/Sebastian-Hernandez.png?w=600&fm=webp",
        "segolene lefebvre" to "https://images.ctfassets.net/lg76kxmf55ue/24fB5CRePuzcg9jHRXc2d7/6136e42e61c716f99676013b39ff6f7e/Segolene-Lefebvre.png?w=600&fm=webp",
        "shakur stevenson" to "https://images.ctfassets.net/lg76kxmf55ue/2VJJt2UK2g29xXYagvCAdE/4d0bb601bb3e6345fc9943441fba2253/ShakurStevenson.png?w=600&fm=webp",
        "stephanie pineiro" to "https://images.ctfassets.net/lg76kxmf55ue/7Dhu8hP0nkGQme5scxfQze/830ebda970f61aeda68de13291791e1f/Stephanie_Pineiro_Aquino.png?w=600&fm=webp",
        "stephen fulton" to "https://images.ctfassets.net/lg76kxmf55ue/3KNK28tpQYSq3VGLJqEtfa/3900cf6a9321854e4236222f99f0fc34/StephenFulton.png?w=600&fm=webp",
        "tj doheny" to "https://images.ctfassets.net/lg76kxmf55ue/6GNfokGG3uq8qKWQU0b7cF/50c17728474ff9ba408ffcf6a470a438/TJDoheny.png?w=600&fm=webp",
        "tasana salapat" to "https://images.ctfassets.net/lg76kxmf55ue/511ZWHOP1rgUpgrXJ2D1aq/929cc469d3120751222c8453d689d179/TasanaSalapat.png?w=600&fm=webp",
        "teofimo lopez" to "https://images.ctfassets.net/lg76kxmf55ue/42DJlAj2Ts4io45ckOU3Sn/98543568cb6142c40a2eca236795902d/Teofimo-Lopez.png?w=600&fm=webp",
        "terumi nuki" to "https://images.ctfassets.net/lg76kxmf55ue/QpMlkhSNKxGO5EQrLVvcl/760d201a12fd568f4fe9d5bc361314f5/terumi_nuki.png?w=600&fm=webp",
        "tyson fury" to "https://images.ctfassets.net/lg76kxmf55ue/5Zq3C833K0FOZWWs1yk7BW/13373fd298a5e7999de4c4e4c0619c36/TysonFury.png?w=600&fm=webp",
        "uisma lima" to "https://images.ctfassets.net/lg76kxmf55ue/6H41KFmAg3BmzUSs9It8MQ/bee79f364b38e1733b55e0c90c807c2b/UismaLima.png?w=600&fm=webp",
        "vanessa lepage-joanisse" to "https://images.ctfassets.net/lg76kxmf55ue/3gpxxDcmBfvxtu01jrRTXN/ac8e2754972d3c7b6a4c943b5cb06f63/Vanessa_Lepage-Joanisse.png?w=600&fm=webp",
        "vincent astrolabio" to "https://images.ctfassets.net/lg76kxmf55ue/20btNl2ybT2TEMzdOF45Ce/5b90fd3a4e26a5792235632355d0a109/VincentAstrolabio.png?w=600&fm=webp",
        "william zepeda" to "https://images.ctfassets.net/lg76kxmf55ue/2DGhFN9NoV3hXdXmaUSwPE/339e733e2acd1f02022699aad2c12c00/WilliamZepeda.png?w=600&fm=webp",
        "xander zayas" to "https://images.ctfassets.net/lg76kxmf55ue/3ITn1ECyaIRtsRtzj4w3ig/f000bde294ff8bf324124919415c4c2f/XanderZayas.png?w=600&fm=webp",
        "yamileth mercado" to "https://images.ctfassets.net/lg76kxmf55ue/5NQjS4bnWOHMwSeG4yPac7/42278e68368ab81e55f8e5ce1dcbd637/Yamileth-Mercado.png?w=600&fm=webp",
        "ye joon kim" to "https://images.ctfassets.net/lg76kxmf55ue/1tZcN2BrXUfggxQVo8tcQI/c1579fba6f7bfadd1b7f0bd1e1cf8e97/YeJoonKim.png?w=600&fm=webp",
        "yuliahn luna avila" to "https://images.ctfassets.net/lg76kxmf55ue/5FdxypUQJOqXipFncEq7F1/7b61b455ca764e95739a23592086d7c6/yuliahn_luna_avila.png?w=600&fm=webp",
    )
}
private val mma by lazy {
    mapOf(
        "alex pereira" to "https://a.espncdn.com/i/headshots/mma/players/full/4705658.png",
        "alex perez" to "https://a.espncdn.com/i/headshots/mma/players/full/3155425.png",
        "alexander volkanovski" to "https://a.espncdn.com/i/headshots/mma/players/full/3949584.png",
        "alexandre pantoja" to "https://a.espncdn.com/i/headshots/mma/players/full/2560746.png",
        "amir albazi" to "https://a.espncdn.com/i/headshots/mma/players/full/4684848.png",
        "arman tsarukyan" to "https://a.espncdn.com/i/headshots/mma/players/full/4419372.png",
        "asu almabayev" to "https://a.espncdn.com/i/headshots/mma/players/full/4294926.png",
        "belal muhammad" to "https://a.espncdn.com/i/headshots/mma/players/full/3172112.png",
        "brandon moreno" to "https://a.espncdn.com/i/headshots/mma/players/full/3027545.png",
        "brandon royval" to "https://a.espncdn.com/i/headshots/mma/players/full/4239928.png",
        "carlos ulberg" to "https://a.espncdn.com/i/headshots/mma/players/full/4695736.png",
        "charles oliveira" to "https://a.espncdn.com/i/headshots/mma/players/full/2504169.png",
        "ciryl gane" to "https://a.espncdn.com/i/headshots/mma/players/full/4426000.png",
        "conor mcgregor" to "https://a.espncdn.com/i/headshots/mma/players/full/3022677.png",
        "cory sandhagen" to "https://a.espncdn.com/i/headshots/mma/players/full/4294504.png",
        "diego lopes" to "https://a.espncdn.com/i/headshots/mma/players/full/4881999.png",
        "dricus du plessis" to "https://a.espncdn.com/i/headshots/mma/players/full/3166126.png",
        "dustin poirier" to "https://a.espncdn.com/i/headshots/mma/players/full/2506549.png",
        "ilia topuria" to "https://a.espncdn.com/i/headshots/mma/players/full/4350812.png",
        "islam makhachev" to "https://a.espncdn.com/i/headshots/mma/players/full/3332412.png",
        "israel adesanya" to "https://a.espncdn.com/i/headshots/mma/players/full/4285679.png",
        "jamahal hill" to "https://a.espncdn.com/i/headshots/mma/players/full/4425355.png",
        "jon jones" to "https://a.espncdn.com/i/headshots/mma/players/full/2335639.png",
        "joshua van" to "https://a.espncdn.com/i/headshots/mma/players/full/5120301.png",
        "justin gaethje" to "https://a.espncdn.com/i/headshots/mma/players/full/3022345.png",
        "khabib nurmagomedov" to "https://a.espncdn.com/i/headshots/mma/players/full/2611557.png",
        "khamzat chimaev" to "https://a.espncdn.com/i/headshots/mma/players/full/4684751.png",
        "kyoji horiguchi" to "https://a.espncdn.com/i/headshots/mma/players/full/2613374.png",
        "leon edwards" to "https://a.espncdn.com/i/headshots/mma/players/full/3152929.png",
        "manel kape" to "https://a.espncdn.com/i/headshots/mma/players/full/4236504.png",
        "mario bautista" to "https://a.espncdn.com/i/headshots/mma/players/full/4410868.png",
        "max holloway" to "https://a.espncdn.com/i/headshots/mma/players/full/2614933.png",
        "merab dvalishvili" to "https://a.espncdn.com/i/headshots/mma/players/full/3948572.png",
        "mitch mckee" to "https://pflmma-prod.s3.amazonaws.com/fighters/bodyshots/9fcfc2aae7d1b0088680b17b564a3c05-1-1.png",
        "nate diaz" to "https://a.espncdn.com/i/headshots/mma/players/full/2335679.png",
        "paddy pimblett" to "https://a.espncdn.com/i/headshots/mma/players/full/4008549.png",
        "payton talbott" to "https://a.espncdn.com/i/headshots/mma/players/full/5144008.png",
        "petr yan" to "https://a.espncdn.com/i/headshots/mma/players/full/4293517.png",
        "ramazan temirov" to "https://a.espncdn.com/i/headshots/mma/players/full/4895691.png",
        "sean o'malley" to "https://a.espncdn.com/i/headshots/mma/players/full/4205093.png",
        "sean strickland" to "https://a.espncdn.com/i/headshots/mma/players/full/3093653.png",
        "song yadong" to "https://a.espncdn.com/i/headshots/mma/players/full/3151289.png",
        "steve erceg" to "https://a.espncdn.com/i/headshots/mma/players/full/4997217.png",
        "sumudaerji" to "https://a.espncdn.com/i/headshots/mma/players/full/4405109.png",
        "tagir ulanbekov" to "https://a.espncdn.com/i/headshots/mma/players/full/4294924.png",
        "tatsuro taira" to "https://a.espncdn.com/i/headshots/mma/players/full/4917772.png",
        "taylor lapilus" to "https://pflmma-prod.s3.amazonaws.com/fighters/bodyshots/eb4346857bf1d43b3583cd64920a46bb-2-1.png",
        "tim elliott" to "https://a.espncdn.com/i/headshots/mma/players/full/2614020.png",
        "tom aspinall" to "https://a.espncdn.com/i/headshots/mma/players/full/4010976.png",
        "umar nurmagomedov" to "https://a.espncdn.com/i/headshots/mma/players/full/4569549.png",
    )
}
