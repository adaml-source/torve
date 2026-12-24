package com.torve.data.replays

/**
 * Only team identifiers, public aliases and colours from ESPN and EuroLeague team directories.
 * No fixtures, records, scores or website-supplied image links. Ambiguous aliases
 * fall back to text and no user search strings are sent to the image CDN.
 */
internal object ReplayClubs {
    private fun key(value: String) = buildString {
        for (c in value.lowercase()) if (c.isLetterOrDigit()) append(when (c) {
            'ç','ć','č' -> 'c'
            'ä','á','à' -> 'a'
            'ö','ó' -> 'o'
            'ğ' -> 'g'
            'ü','ú' -> 'u'
            'é','è' -> 'e'
            'ı','í' -> 'i'
            'ş','š' -> 's'
            'ž' -> 'z'
            else -> c
        })
    }
    private val colors = mutableMapOf<String, Int>()
    private val table by lazy {
        val lookup = mutableMapOf<String, MutableSet<String>>()
        for (row in directory.lineSequence() + basketball.lineSequence() + football.lineSequence()) {
            val fields = row.split('|')
            val path = if (fields[0] == "cfb") "ncaa" else fields[0]
            val url = if (fields[0] == "euro") fields[1] else "https://a.espncdn.com/i/teamlogos/"+path+"/500/"+fields[1]+".png"
            colors[url] = fields[2].toInt(16)
            for (name in fields.drop(3)) {
                lookup.getOrPut(fields[0] + ":" + key(name)) { mutableSetOf() }.add(url)
            }
        }
        lookup
    }
    fun rgb(url: String): Int = colors[url] ?: 0x334059
    // A seed describes the tournament entry, not the team's identity.
    // Keep rankings in the visible matchup, but never let them change crest resolution.
    private val ranking = Regex("""(?i)^\s*(?:(?:#|No\.?\s*)\s*\d{1,3}|\(\d{1,3}\)|\[\d{1,3}])\s+""")

    fun pair(sport: String, league: String, title: String): List<String> {
        val code = when (sport) {
            "Basketball" -> when (league) {
                "NBA" -> "nba"
                "WNBA" -> "wnba"
                "NCAA Basketball" -> "ncaa"
                "EuroLeague" -> "euro"
                else -> return emptyList()
            }
            "Football" -> "soccer"
            "American football" -> if (league == "NCAA Football") "cfb" else "nfl"
            "Hockey" -> if (league == "NHL") "nhl" else return emptyList()
            "Baseball" -> if (league == "MLB") "mlb" else return emptyList()
            else -> return emptyList()
        }
        val sides = title.split(" vs ")
        if (sides.size != 2) return emptyList()
        return sides.map { name ->
            val club = if (code == "ncaa" || code == "cfb") name.replace(ranking, "") else name
            table[code + ":" + key(club)]?.singleOrNull() ?: return emptyList()
        }.distinct().takeIf { it.size == 2 }.orEmpty()
    }

    // league | crest ID | primary RGB | display name and known aliases
    private const val directory = """mlb|ari|aa182c|Arizona Diamondbacks|Diamondbacks|ARI
mlb|ath|003831|Athletics|ATH
mlb|atl|0c2340|Atlanta Braves|Braves|ATL
mlb|bal|df4601|Baltimore Orioles|Orioles|BAL
mlb|bos|0d2b56|Boston Red Sox|Red Sox|BOS
mlb|chc|0e3386|Chicago Cubs|Cubs|CHC
mlb|chw|000000|Chicago White Sox|White Sox|CHW
mlb|cin|c6011f|Cincinnati Reds|Reds|CIN
mlb|cle|002b5c|Cleveland Guardians|Guardians|CLE
mlb|col|33006f|Colorado Rockies|Rockies|COL
mlb|det|0a2240|Detroit Tigers|Tigers|DET
mlb|hou|002d62|Houston Astros|Astros|HOU
mlb|kc|004687|Kansas City Royals|Royals|KC
mlb|laa|ba0021|Los Angeles Angels|Angels|LAA
mlb|lad|005a9c|Los Angeles Dodgers|Dodgers|LAD
mlb|mia|00a3e0|Miami Marlins|Marlins|MIA
mlb|mil|13294b|Milwaukee Brewers|Brewers|MIL
mlb|min|031f40|Minnesota Twins|Twins|MIN
mlb|nym|002d72|New York Mets|Mets|NYM
mlb|nyy|132448|New York Yankees|Yankees|NYY
mlb|phi|e81828|Philadelphia Phillies|Phillies|PHI
mlb|pit|000000|Pittsburgh Pirates|Pirates|PIT
mlb|sd|2f241d|San Diego Padres|Padres|SD
mlb|sea|005c5c|Seattle Mariners|Mariners|SEA
mlb|sf|000000|San Francisco Giants|Giants|SF
mlb|stl|be0a14|St. Louis Cardinals|Cardinals|STL
mlb|tb|092c5c|Tampa Bay Rays|Rays|TB
mlb|tex|003278|Texas Rangers|Rangers|TEX
mlb|tor|134a8e|Toronto Blue Jays|Blue Jays|TOR
mlb|wsh|ab0003|Washington Nationals|Nationals|WSH
nba|atl|c8102e|Atlanta Hawks|Hawks|ATL
nba|bkn|000000|Brooklyn Nets|Nets|BKN
nba|bos|008348|Boston Celtics|Celtics|BOS
nba|cha|008ca8|Charlotte Hornets|Hornets|CHA
nba|chi|ce1141|Chicago Bulls|Bulls|CHI
nba|cle|860038|Cleveland Cavaliers|Cavaliers|CLE
nba|dal|0064b1|Dallas Mavericks|Mavericks|DAL
nba|den|0e2240|Denver Nuggets|Nuggets|DEN
nba|det|1d428a|Detroit Pistons|Pistons|DET
nba|gs|fdb927|Golden State Warriors|Warriors|GS
nba|hou|ce0e2d|Houston Rockets|Rockets|HOU
nba|ind|0c2340|Indiana Pacers|Pacers|IND
nba|lac|12173f|LA Clippers|Clippers|LAC
nba|lal|552583|Los Angeles Lakers|Lakers|LAL|LA Lakers
nba|mem|5d76a9|Memphis Grizzlies|Grizzlies|MEM
nba|mia|98002e|Miami Heat|Heat|MIA
nba|mil|00471b|Milwaukee Bucks|Bucks|MIL
nba|min|266092|Minnesota Timberwolves|Timberwolves|MIN
nba|no|0a2240|New Orleans Pelicans|Pelicans|NO
nba|ny|1d428a|New York Knicks|Knicks|NY
nba|okc|007ac1|Oklahoma City Thunder|Thunder|OKC
nba|orl|0150b5|Orlando Magic|Magic|ORL
nba|phi|1d428a|Philadelphia 76ers|76ers|PHI
nba|phx|29127a|Phoenix Suns|Suns|PHX
nba|por|e03a3e|Portland Trail Blazers|Trail Blazers|POR
nba|sa|000000|San Antonio Spurs|Spurs|SA
nba|sac|5a2d81|Sacramento Kings|Kings|SAC
nba|tor|d91244|Toronto Raptors|Raptors|TOR
nba|utah|4e008e|Utah Jazz|Jazz|UTAH
nba|wsh|e31837|Washington Wizards|Wizards|WSH
nfl|ari|a40227|Arizona Cardinals|Cardinals|ARI
nfl|atl|a71930|Atlanta Falcons|Falcons|ATL
nfl|bal|29126f|Baltimore Ravens|Ravens|BAL
nfl|buf|00338d|Buffalo Bills|Bills|BUF
nfl|car|0085ca|Carolina Panthers|Panthers|CAR
nfl|chi|0b1c3a|Chicago Bears|Bears|CHI
nfl|cin|fb4f14|Cincinnati Bengals|Bengals|CIN
nfl|cle|472a08|Cleveland Browns|Browns|CLE
nfl|dal|002a5c|Dallas Cowboys|Cowboys|DAL
nfl|den|0a2343|Denver Broncos|Broncos|DEN
nfl|det|0076b6|Detroit Lions|Lions|DET
nfl|gb|204e32|Green Bay Packers|Packers|GB
nfl|hou|021018|Houston Texans|Texans|HOU
nfl|ind|003b75|Indianapolis Colts|Colts|IND
nfl|jax|007487|Jacksonville Jaguars|Jaguars|JAX
nfl|kc|e31837|Kansas City Chiefs|Chiefs|KC
nfl|lac|0080c6|Los Angeles Chargers|Chargers|LAC
nfl|lar|003594|Los Angeles Rams|Rams|LAR
nfl|lv|000000|Las Vegas Raiders|Raiders|LV
nfl|mia|008e97|Miami Dolphins|Dolphins|MIA
nfl|min|4f2683|Minnesota Vikings|Vikings|MIN
nfl|ne|002a5c|New England Patriots|Patriots|NE
nfl|no|d3bc8d|New Orleans Saints|Saints|NO
nfl|nyg|003c7f|New York Giants|Giants|NYG
nfl|nyj|115740|New York Jets|Jets|NYJ
nfl|phi|06424d|Philadelphia Eagles|Eagles|PHI
nfl|pit|000000|Pittsburgh Steelers|Steelers|PIT
nfl|sea|002a5c|Seattle Seahawks|Seahawks|SEA
nfl|sf|aa0000|San Francisco 49ers|49ers|SF
nfl|tb|bd1c36|Tampa Bay Buccaneers|Buccaneers|TB
nfl|ten|4495d2|Tennessee Titans|Titans|TEN
nfl|wsh|5a1414|Washington Commanders|Commanders|WSH
nhl|ana|fc4c02|Anaheim Ducks|Ducks|ANA
nhl|bos|231f20|Boston Bruins|Bruins|BOS
nhl|buf|00468b|Buffalo Sabres|Sabres|BUF
nhl|car|e30426|Carolina Hurricanes|Hurricanes|CAR
nhl|cbj|002d62|Columbus Blue Jackets|Blue Jackets|CBJ
nhl|cgy|dd1a32|Calgary Flames|Flames|CGY
nhl|chi|e31937|Chicago Blackhawks|Blackhawks|CHI
nhl|col|860038|Colorado Avalanche|Avalanche|COL
nhl|dal|20864c|Dallas Stars|Stars|DAL
nhl|det|e30526|Detroit Red Wings|Red Wings|DET
nhl|edm|00205b|Edmonton Oilers|Oilers|EDM
nhl|fla|e51937|Florida Panthers|Panthers|FLA
nhl|la|121212|Los Angeles Kings|Kings|LA
nhl|min|124734|Minnesota Wild|Wild|MIN
nhl|mtl|c41230|Montreal Canadiens|Canadiens|MTL
nhl|nj|e30b2b|New Jersey Devils|Devils|NJ
nhl|nsh|fdba31|Nashville Predators|Predators|NSH
nhl|nyi|00529b|New York Islanders|Islanders|NYI
nhl|nyr|0056ae|New York Rangers|Rangers|NYR
nhl|ott|dd1a32|Ottawa Senators|Senators|OTT
nhl|phi|fe5823|Philadelphia Flyers|Flyers|PHI
nhl|pit|000000|Pittsburgh Penguins|Penguins|PIT
nhl|sea|000d33|Seattle Kraken|Kraken|SEA
nhl|sj|00788a|San Jose Sharks|Sharks|SJ
nhl|stl|0070b9|St. Louis Blues|Blues|STL
nhl|tb|003e7e|Tampa Bay Lightning|Lightning|TB
nhl|tor|003e7e|Toronto Maple Leafs|Maple Leafs|TOR
nhl|utah|000000|Utah Mammoth|Mammoth|UTAH
nhl|van|003e7e|Vancouver Canucks|Canucks|VAN
nhl|vgk|344043|Vegas Golden Knights|Golden Knights|VGK
nhl|wpg|002d62|Winnipeg Jets|Jets|WPG
nhl|wsh|d71830|Washington Capitals|Capitals|WSH
soccer|101|ffffff|Rayo Vallecano|Rayo
soccer|102|ffff00|Villarreal
soccer|103|e4002b|AC Milan|Milan
soccer|10388|000000|SV Elversberg|Elversberg
soccer|104|990a2c|AS Roma
soccer|105|1157bf|Atalanta
soccer|1068|ca3624|Atlético Madrid|Atlético|Atletico Madrid
soccer|107|04043d|Bologna
soccer|10739|051f31|Philadelphia Union|Philadelphia
soccer|109|4c1d84|Fiorentina
soccer|110|00239c|Internazionale|Inter Milan|Inter Milan|Inter
soccer|111|000000|Juventus
soccer|112|74bde7|Lazio
soccer|113|FCED0B|Lecce
soccer|114|0677d2|Napoli
soccer|11420|ffffff|RB Leipzig
soccer|11429|000000|Samsunspor
soccer|115|19161D|Parma
soccer|118|19161D|Udinese
soccer|12011|60269e|Orlando City SC|Orlando
soccer|122|ffffff|FC Cologne|Cologne
soccer|12215|C60000|Santa Clara
soccer|12216|ffea01|Estoril
soccer|124|ffee00|Borussia Dortmund|Dortmund|BVB
soccer|125|ffffff|Eintracht Frankfurt|Frankfurt
soccer|126|DA0308|SC Freiburg|Freiburg
soccer|12698|FFFFFF|FC Famalicao
soccer|127|1a26af|Hamburg SV|Hamburg
soccer|131|DA0308|Bayer Leverkusen|Leverkusen
soccer|132|dc052d|Bayern Munich|Bayern|Bayern München|FC Bayern München
soccer|132334|000000|Çorum FK
soccer|132335|000000|Amed SFK
soccer|133|0000dd|Schalke 04|Schalke
soccer|134|ffffff|VfB Stuttgart|Stuttgart
soccer|137|03915c|Werder Bremen|Bremen
soccer|139|DF1B27|Ajax Amsterdam|Ajax
soccer|140|ef2f24|AZ Alkmaar
soccer|142|ef2f24|Feyenoord Rotterdam|Feyenoord
soccer|143|FCEE33|Fortuna Sittard|Fortuna
soccer|145|ffffff|FC Groningen
soccer|146|003eff|Heerenveen
soccer|147|ef2f24|NEC Nijmegen|NEC
soccer|148|ef2f24|PSV Eindhoven|PSV
soccer|151|F31522|Sparta Rotterdam|Sparta
soccer|152|F31522|FC Twente
soccer|153|F31522|FC Utrecht
soccer|1538|C8142F|Levante
soccer|156|1a316b|Willem II
soccer|15784|ffea01|Arouca
soccer|160|011F68|Paris Saint-Germain|PSG|PSG
soccer|166|c2051b|Lille
soccer|167|ffffff|Lyon
soccer|169|ef2f24|Stade Rennais|Rennes
soccer|170|0000bf|Troyes
soccer|172|ffffff|AJ Auxerre|Auxerre
soccer|17362|000000|Minnesota United FC|Minnesota
soccer|174|E91514|AS Monaco|Monaco
soccer|175|E91514|Lens
soccer|17530|000000|Venezia
soccer|176|ffffff|Marseille
soccer|17606|9fd2ff|New York City FC|NYCFC
soccer|179|560080|Toulouse
soccer|180|0000bf|Strasbourg
soccer|182|7ccdef|Chicago Fire FC|Chicago
soccer|18267|003087|FC Cincinnati|Cincinnati
soccer|183|000000|Columbus Crew|Columbus
soccer|184|8a2432|Colorado Rapids|Colorado
soccer|18418|9d2235|Atlanta United FC|Atlanta
soccer|185|c6093b|FC Dallas|Dallas
soccer|186|a7c6ed|Sporting Kansas City|Kansas City
soccer|187|00235d|LA Galaxy
soccer|189|022166|New England Revolution|New England
soccer|1895|ffffff|Besiktas
soccer|18966|000000|LAFC
soccer|18986|ece83a|Nashville SC|Nashville
soccer|190|ba0c2f|Red Bull New York|Red Bull NY
soccer|191|003da6|San Jose Earthquakes|San Jose
soccer|19267|000000|Erzurum BB|Erzurum
soccer|1929|ca281d|Benfica
soccer|193|000000|D.C. United
soccer|20070|000000|Gaziantep FK|Gaziantep
soccer|20232|231f20|Inter Miami CF|Miami
soccer|20729|000000|Eyupspor
soccer|20906|00b140|Austin FC|Austin
soccer|21300|0085ca|Charlotte FC|Charlotte
soccer|21581|000000|Casa Pia
soccer|21607|000000|Académico de Viseu|Académico
soccer|21610|3B8132|Estrela
soccer|21613|0047AB|Alverca
soccer|21812|ec1458|St. Louis CITY SC|St. Louis
soccer|21922|000000|Sabah FK|Sabah
soccer|2250|008127|Sporting CP|Sporting
soccer|22529|697a7C|San Diego FC|San Diego
soccer|239|9f0000|Torino
soccer|243|ffffff|Sevilla
soccer|244|288A00|Real Betis|Betis
soccer|2502|ef2f24|Nice
soccer|2565|0000d4|PEC Zwolle
soccer|2566|000000|Excelsior
soccer|2572|4169E1|Como
soccer|268|ffffff|Borussia Mönchengladbach|Gladbach
soccer|2697|d62b11|Le Mans
soccer|2726|307B64|ADO Den Haag
soccer|273|f46100|Lorient
soccer|2922|0000ff|Getafe
soccer|2925|282846|Cagliari
soccer|2950|DA0308|Mainz
soccer|2980|FCEE33|Bodo/Glimt
soccer|2994|de1f26|Braga
soccer|306|f28800|Hull City|Hull
soccer|3236|011F68|Le Havre AC
soccer|3263|08305d|Genoa
soccer|3307|0000dd|SC Paderborn 07|Paderborn
soccer|331|0606fa|Brighton & Hove Albion|Brighton
soccer|337|f42727|Brentford
soccer|3472|000000|C.D. Nacional|Nacional
soccer|349|f42727|AFC Bournemouth|Bournemouth
soccer|357|ffffff|Leeds United|Leeds
soccer|359|e20520|Arsenal|Arsenal FC
soccer|360|da020e|Manchester United|Man Utd|Man United
soccer|361|000000|Newcastle United|Newcastle
soccer|362|660e36|Aston Villa
soccer|363|144992|Chelsea
soccer|364|d11317|Liverpool|Liverpool FC
soccer|366|EB172B|Sunderland
soccer|367|ffffff|Tottenham Hotspur|Spurs|Tottenham
soccer|368|0606fa|Everton
soccer|3696|288A00|Moreirense
soccer|3699|de1f26|Gil Vicente
soccer|370|ffffff|Fulham
soccer|3706|F80017|Go Ahead Eagles
soccer|373|0000fa|Ipswich Town|Ipswich
soccer|3735|C60000|Telstar
soccer|3736|FCEE33|SC Cambuur|Cambuur
soccer|3751|288A00|Elche
soccer|382|99c5ea|Manchester City|Man City
soccer|3822|3b8649|Rio Ave
soccer|384|0202fb|Crystal Palace|C Palace
soccer|3841|ffffff|FC Augsburg|Augsburg
soccer|388|87cced|Coventry City|Coventry
soccer|393|c8102e|Nottingham Forest|Nottm Forest
soccer|3997|0fa653|Sassuolo
soccer|4007|C8142F|Monza
soccer|4057|FACF08|Frosinone
soccer|432|aa0031|Galatasaray
soccer|436|ffff00|Fenerbahce
soccer|437|0000dd|FC Porto
soccer|4411|ffffff|LASK Linz
soccer|4771|a32035|Real Salt Lake|Salt Lake
soccer|493|ff5900|Shakhtar Donetsk|Shakhtar
soccer|494|dc1f26|Slavia Prague
soccer|510|000080|Viking FK
soccer|521|81c0ff|Slovan Bratislava|S Bratislava
soccer|5309|ffffff|Vitória de Guimaraes|Vitória 
soccer|552|008222|Maritimo
soccer|570|0081ff|Club Brugge
soccer|598|DA0308|1. FC Union Berlin|Union Berlin
soccer|6077|ff6b00|Houston Dynamo FC|Houston
soccer|6851|000000|Paris FC
soccer|6870|000000|Kasimpasa
soccer|6997|ef2f24|Brest
soccer|7318|aa182c|Toronto FC|Toronto
soccer|7648|288A00|Konyaspor
soccer|7656|000000|Caykur Rizespor
soccer|7868|1a1a1a|Angers
soccer|789|000000|Goztepe
soccer|7911|003399|TSG Hoffenheim|Hoffenheim
soccer|7914|ff6600|Istanbul Basaksehir|Istanbul BB
soccer|83|990000|Barcelona|FC Barcelona
soccer|85|6cace4|Celta Vigo
soccer|86|ffffff|Real Madrid
soccer|87|ffffff|Racing Santander|Racing
soccer|88|3366CC|Espanyol
soccer|887|ffff00|AEK Athens
soccer|89|3366CC|Real Sociedad
soccer|90|3366CC|Deportivo
soccer|9078|000000|Alanyaspor
soccer|93|C8142F|Athletic Club|Athletic
soccer|94|ffffff|Valencia
soccer|96|0000ff|Alavés
soccer|97|cd0000|Osasuna
soccer|9720|003da6|CF Montréal
soccer|9723|2c5234|Portland Timbers|Portland
soccer|9726|2dc84d|Seattle Sounders FC|Seattle
soccer|9727|ffffff|Vancouver Whitecaps|Vancouver
soccer|99|b9e8f0|Málaga
soccer|995|000000|Kocaelispor
soccer|996|000000|Genclerbirligi|Genclerbirli
soccer|997|5699eb|Trabzonspor
wnba|atl|e31837|Atlanta Dream|Dream|ATL
wnba|chi|5091cd|Chicago Sky|Sky|CHI
wnba|dal|002b5c|Dallas Wings|Wings|DAL
wnba|gs|b38fcf|Golden State Valkyries|Valkyries|GS
wnba|hou|ce0e2d|Houston Comets|Comets|HOU
wnba|ind|002d62|Indiana Fever|Fever|IND
wnba|la|552583|Los Angeles Sparks|Sparks|LA
wnba|lv|a7a8aa|Las Vegas Aces|Aces|LV
wnba|min|266092|Minnesota Lynx|Lynx|MIN
wnba|ny|86cebc|New York Liberty|Liberty|NY
wnba|phx|3c286e|Phoenix Mercury|Mercury|PHX
wnba|por|cee5eb|Portland Fire|Fire|POR
wnba|sea|2c5235|Seattle Storm|Storm|SEA
wnba|tor|33476D|Toronto Tempo|Tempo|TOR
wnba|wsh|e03a3e|Washington Mystics|Mystics|WSH"""

    // ESPN Division I basketball identities and EuroLeague club identities (2024–26).
    // Only ingest official crest URLs. Neither standings nor replay images are used.
    private const val basketball = """ncaa|2000|592d82|Abilene Christian Wildcats|Abilene Christian|Abilene Chrstn|ACU
ncaa|2005|003594|Air Force Falcons|Air Force|AF
ncaa|2006|041e42|Akron Zips|Akron|AKR
ncaa|2010|790000|Alabama A&M Bulldogs|Alabama A&M|AAMU
ncaa|333|9e1b32|Alabama Crimson Tide|Alabama|ALA
ncaa|2011|e9a900|Alabama State Hornets|Alabama State|Alabama St|ALST
ncaa|2016|4b0058|Alcorn State Braves|Alcorn State|Alcorn St|ALCN
ncaa|44|c41130|American University Eagles|American University|American|AMER
ncaa|2026|000000|App State Mountaineers|App State|APP
ncaa|9|ffc627|Arizona State Sun Devils|Arizona State|Arizona St|ASU
ncaa|12|cc0033|Arizona Wildcats|Arizona|ARIZ
ncaa|8|a32136|Arkansas Razorbacks|Arkansas|ARK
ncaa|2032|cc092f|Arkansas State Red Wolves|Arkansas State|Arkansas St|ARST
ncaa|2029|e0aa0f|Arkansas-Pine Bluff Golden Lions|Arkansas-Pine Bluff|AR-Pine Bluff|UAPB
ncaa|349|000000|Army Black Knights|Army|ARMY
ncaa|2|002b5c|Auburn Tigers|Auburn|AUB
ncaa|2046|8e0b0b|Austin Peay Governors|Austin Peay|APSU
ncaa|252|0047ba|BYU Cougars|BYU
ncaa|2050|ba0c2f|Ball State Cardinals|Ball State|BALL
ncaa|239|154734|Baylor Bears|Baylor|BAY
ncaa|91|000000|Bellarmine Knights|Bellarmine|BELL
ncaa|2057|182142|Belmont Bruins|Belmont|BEL
ncaa|2065|7b1831|Bethune-Cookman Wildcats|Bethune-Cookman|Bethune|BCU
ncaa|2066|00614A|Binghamton Bearcats|Binghamton|BING
ncaa|68|0033a0|Boise State Broncos|Boise State|Boise St|BOIS
ncaa|103|8c2232|Boston College Eagles|Boston College|BC
ncaa|104|cc0000|Boston University Terriers|Boston University|Boston U|BU
ncaa|189|fd5000|Bowling Green Falcons|Bowling Green|BGSU
ncaa|71|b70002|Bradley Braves|Bradley|BRAD
ncaa|225|411e09|Brown Bears|Brown|BRWN
ncaa|2803|000000|Bryant Bulldogs|Bryant|BRY
ncaa|2083|000060|Bucknell Bison|Bucknell|BUCK
ncaa|2084|005bbb|Buffalo Bulls|Buffalo|BUF
ncaa|2086|0d1361|Butler Bulldogs|Butler|BTLR
ncaa|13|1E4D2B|Cal Poly Mustangs|Cal Poly|CP
ncaa|2934|003BAB|Cal State Bakersfield Roadrunners|Cal State Bakersfield|Bakersfield|CSUB
ncaa|2239|003767|Cal State Fullerton Titans|Cal State Fullerton|Fullerton|CSUF
ncaa|2463|b50000|Cal State Northridge Matadors|Cal State Northridge|CSU Northridge|CSUN
ncaa|2856|000080|California Baptist Lancers|California Baptist|CA Baptist|CBU
ncaa|25|041e42|California Golden Bears|California|CAL
ncaa|2097|000000|Campbell Fighting Camels|Campbell|CAM
ncaa|2099|004a81|Canisius Golden Griffins|Canisius|CAN
ncaa|2110|a7a9ac|Central Arkansas Bears|Central Arkansas|C Arkansas|CARK
ncaa|2115|1B49A2|Central Connecticut Blue Devils|Central Connecticut|C Connecticut|CCSU
ncaa|2117|4c0027|Central Michigan Chippewas|Central Michigan|C Michigan|CMU
ncaa|232|7a2531|Charleston Cougars|Charleston|COFC
ncaa|2127|2e3192|Charleston Southern Buccaneers|Charleston Southern|Charleston So|CHSO
ncaa|2429|005035|Charlotte 49ers|Charlotte|CLT
ncaa|236|00386b|Chattanooga Mocs|Chattanooga|UTC
ncaa|2130|006700|Chicago State Cougars|Chicago State|Chicago St|CHST
ncaa|2132|000000|Cincinnati Bearcats|Cincinnati|CIN
ncaa|228|f56600|Clemson Tigers|Clemson|CLEM
ncaa|325|006633|Cleveland State Vikings|Cleveland State|Cleveland St|CLE
ncaa|324|006f71|Coastal Carolina Chanticleers|Coastal Carolina|Coastal|CCU
ncaa|2142|821019|Colgate Raiders|Colgate|COLG
ncaa|38|cfb87c|Colorado Buffaloes|Colorado|COLO
ncaa|36|004c23|Colorado State Rams|Colorado State|Colorado St|CSU
ncaa|171|7ba4db|Columbia Lions|Columbia|COLU
ncaa|2154|2e3192|Coppin State Eagles|Coppin State|Coppin St|COPP
ncaa|172|b31b1b|Cornell Big Red|Cornell|COR
ncaa|156|005ca9|Creighton Bluejays|Creighton|CREI
ncaa|159|005730|Dartmouth Big Green|Dartmouth|DART
ncaa|2166|000000|Davidson Wildcats|Davidson|DAV
ncaa|2168|004B8D|Dayton Flyers|Dayton|DAY
ncaa|305|2d649c|DePaul Blue Demons|DePaul|DEP
ncaa|48|00539f|Delaware Blue Hens|Delaware|DEL
ncaa|2169|009cdb|Delaware State Hornets|Delaware State|Delaware St|DSU
ncaa|2172|98002e|Denver Pioneers|Denver|DEN
ncaa|2174|165b9e|Detroit Mercy Titans|Detroit Mercy|DETM
ncaa|2181|005596|Drake Bulldogs|Drake|DRKE
ncaa|2182|020260|Drexel Dragons|Drexel|DREX
ncaa|150|00539b|Duke Blue Devils|Duke|DUKE
ncaa|2184|002D62|Duquesne Dukes|Duquesne|DUQ
ncaa|151|582c83|East Carolina Pirates|East Carolina|ECU
ncaa|2193|002d61|East Tennessee State Buccaneers|East Tennessee State|ETSU
ncaa|2837|000000|East Texas A&M Lions|East Texas A&M|ETAM
ncaa|2197|000000|Eastern Illinois Panthers|Eastern Illinois|E Illinois|EIU
ncaa|2198|660819|Eastern Kentucky Colonels|Eastern Kentucky|E Kentucky|EKU
ncaa|2199|006938|Eastern Michigan Eagles|Eastern Michigan|E Michigan|EMU
ncaa|331|a10022|Eastern Washington Eagles|Eastern Washington|E Washington|EWU
ncaa|2210|020303|Elon Phoenix|Elon|ELON
ncaa|339|663399|Evansville Purple Aces|Evansville|EVAN
ncaa|2217|000000|Fairfield Stags|Fairfield|FAIR
ncaa|161|72293c|Fairleigh Dickinson Knights|Fairleigh Dickinson|FDU
ncaa|50|F89728|Florida A&M Rattlers|Florida A&M|FAMU
ncaa|2226|003366|Florida Atlantic Owls|Florida Atlantic|FAU
ncaa|57|0021a5|Florida Gators|Florida|FLA
ncaa|526|00885a|Florida Gulf Coast Eagles|Florida Gulf Coast|FGCU
ncaa|2229|091f3f|Florida International Panthers|Florida International|FIU
ncaa|52|782f40|Florida State Seminoles|Florida State|Florida St|FSU
ncaa|2230|830032|Fordham Rams|Fordham|FOR
ncaa|278|b1102b|Fresno State Bulldogs|Fresno State|Fresno St|FRES
ncaa|231|582c83|Furman Paladins|Furman|FUR
ncaa|2241|c12535|Gardner-Webb Runnin' Bulldogs|Gardner-Webb|GWEB
ncaa|2244|016600|George Mason Patriots|George Mason|GMU
ncaa|45|002843|George Washington Revolutionaries|George Washington|G Washington|GW
ncaa|46|110E42|Georgetown Hoyas|Georgetown|GTWN
ncaa|61|ba0c2f|Georgia Bulldogs|Georgia|UGA
ncaa|290|041e42|Georgia Southern Eagles|Georgia Southern|GA Southern|GASO
ncaa|2247|0039a6|Georgia State Panthers|Georgia State|Georgia St|GAST
ncaa|59|b3a369|Georgia Tech Yellow Jackets|Georgia Tech|GT
ncaa|2250|041e42|Gonzaga Bulldogs|Gonzaga|GONZ
ncaa|2755|ee8601|Grambling Tigers|Grambling|GRAM
ncaa|2253|522398|Grand Canyon Lopes|Grand Canyon|GCU
ncaa|2739|006633|Green Bay Phoenix|Green Bay|GB
ncaa|2261|0067AC|Hampton Pirates|Hampton|HAMP
ncaa|108|990000|Harvard Crimson|Harvard|HARV
ncaa|62|005737|Hawai'i Rainbow Warriors|Hawai'i|HAW
ncaa|2272|330072|High Point Panthers|High Point|HPU
ncaa|2275|003594|Hofstra Pride|Hofstra|HOF
ncaa|107|582c83|Holy Cross Crusaders|Holy Cross|HC
ncaa|2277|00539c|Houston Christian Huskies|Houston Christian|Hou Christian|HCU
ncaa|248|c8102e|Houston Cougars|Houston|HOU
ncaa|47|003a63|Howard Bison|Howard|HOW
ncaa|85|A81F30|IU Indianapolis Jaguars|IU Indianapolis|IU Indy|IUIN
ncaa|304|ef8c00|Idaho State Bengals|Idaho State|Idaho St|IDST
ncaa|70|000000|Idaho Vandals|Idaho|IDHO
ncaa|356|ff5f05|Illinois Fighting Illini|Illinois|ILL
ncaa|2287|CE1126|Illinois State Redbirds|Illinois State|Illinois St|ILST
ncaa|2916|000000|Incarnate Word Cardinals|Incarnate Word|UIW
ncaa|84|970310|Indiana Hoosiers|Indiana|IU
ncaa|282|00669a|Indiana State Sycamores|Indiana State|Indiana St|INST
ncaa|314|6f2c3e|Iona Gaels|Iona|IONA
ncaa|2294|231f20|Iowa Hawkeyes|Iowa|IOWA
ncaa|66|ae192d|Iowa State Cyclones|Iowa State|ISU
ncaa|2296|123297|Jackson State Tigers|Jackson State|Jackson St|JKST
ncaa|294|00523e|Jacksonville Dolphins|Jacksonville|JAX
ncaa|55|cc0000|Jacksonville State Gamecocks|Jacksonville State|Jax State|JXST
ncaa|256|450084|James Madison Dukes|James Madison|JMU
ncaa|140|004b87|Kansas City Roos|Kansas City|KC
ncaa|2305|0051ba|Kansas Jayhawks|Kansas|KU
ncaa|2306|330a57|Kansas State Wildcats|Kansas State|Kansas St|KSU
ncaa|338|fdbb30|Kennesaw State Owls|Kennesaw State|Kennesaw St|KENN
ncaa|2309|002664|Kent State Golden Flashes|Kent State|KENT
ncaa|96|0033a0|Kentucky Wildcats|Kentucky|UK
ncaa|2443|461d7c|LSU New Orleans Privateers|LSU New Orleans|LSU N Orleans|NOLA
ncaa|99|461d76|LSU Tigers|LSU
ncaa|2325|003356|La Salle Explorers|La Salle|LAS
ncaa|322|790000|Lafayette Leopards|Lafayette|LAF
ncaa|2320|000000|Lamar Cardinals|Lamar|LAM
ncaa|2330|334059|Le Moyne Dolphins|Le Moyne|LEM
ncaa|2329|6c2b2a|Lehigh Mountain Hawks|Lehigh|LEH
ncaa|2335|0a254e|Liberty Flames|Liberty|LIB
ncaa|2815|000000|Lindenwood Lions|Lindenwood|LIN
ncaa|288|20366C|Lipscomb Bisons|Lipscomb|LIP
ncaa|2031|AD0000|Little Rock Trojans|Little Rock|LR
ncaa|299|000000|Long Beach State Beach|Long Beach State|Long Beach St|LBSU
ncaa|112358|50c9f7|Long Island University Sharks|Long Island University|Long Island|LIU
ncaa|2344|003273|Longwood Lancers|Longwood|LONG
ncaa|309|ce181e|Louisiana Ragin' Cajuns|Louisiana|UL
ncaa|2348|003087|Louisiana Tech Bulldogs|Louisiana Tech|LT
ncaa|97|c9001f|Louisville Cardinals|Louisville|LOU
ncaa|2350|9d1244|Loyola Chicago Ramblers|Loyola Chicago|LUC
ncaa|2352|76a7a0|Loyola Maryland Greyhounds|Loyola Maryland|Loyola MD|L-MD
ncaa|2351|880029|Loyola Marymount Lions|Loyola Marymount|LMU
ncaa|311|127dbe|Maine Black Bears|Maine|ME
ncaa|2363|4f8537|Manhattan Jaspers|Manhattan|MAN
ncaa|2368|e53730|Marist Red Foxes|Marist|MRST
ncaa|269|003366|Marquette Golden Eagles|Marquette|MARQ
ncaa|276|00b140|Marshall Thundering Herd|Marshall|MRSH
ncaa|2379|5c2301|Maryland Eastern Shore Hawks|Maryland Eastern Shore|MD Eastern|UMES
ncaa|120|ce1126|Maryland Terrapins|Maryland|MD
ncaa|113|881c1c|Massachusetts Minutemen|Massachusetts|UMass|MASS
ncaa|2377|00529C|McNeese Cowboys|McNeese|MCN
ncaa|235|004991|Memphis Tigers|Memphis|MEM
ncaa|2382|ff7f29|Mercer Bears|Mercer|MER
ncaa|2385|000000|Mercyhurst Lakers|Mercyhurst|MERC
ncaa|2771|2f4f93|Merrimack Warriors|Merrimack|MRMK
ncaa|193|c41230|Miami (OH) RedHawks|Miami (OH)|Miami OH|M-OH
ncaa|2390|f47423|Miami Hurricanes|Miami|MIA
ncaa|127|173f35|Michigan State Spartans|Michigan State|Michigan St|MSU
ncaa|130|00274c|Michigan Wolverines|Michigan|MICH
ncaa|2393|036eb7|Middle Tennessee Blue Raiders|Middle Tennessee|MTSU
ncaa|270|000000|Milwaukee Panthers|Milwaukee|MILW
ncaa|135|5e0a2f|Minnesota Golden Gophers|Minnesota|MINN
ncaa|344|5d1725|Mississippi State Bulldogs|Mississippi State|Mississippi St|MSST
ncaa|2400|005328|Mississippi Valley State Delta Devils|Mississippi Valley State|Miss Valley St|MVSU
ncaa|2623|5e0009|Missouri State Bears|Missouri State|Missouri St|MOST
ncaa|142|f1b82d|Missouri Tigers|Missouri|MIZ
ncaa|2405|051844|Monmouth Hawks|Monmouth|MONM
ncaa|149|751D4A|Montana Grizzlies|Montana|MONT
ncaa|147|00205c|Montana State Bobcats|Montana State|Montana St|MTST
ncaa|2413|094FA3|Morehead State Eagles|Morehead State|Morehead St|MORE
ncaa|2415|014786|Morgan State Bears|Morgan State|Morgan St|MORG
ncaa|116|005596|Mount St. Mary's Mountaineers|Mount St. Mary's|Mount St Marys|MSM
ncaa|93|002148|Murray State Racers|Murray State|Murray St|MUR
ncaa|152|cc0000|NC State Wolfpack|NC State|NCSU
ncaa|2885|EE3024|NJIT Highlanders|NJIT
ncaa|2426|00225b|Navy Midshipmen|Navy|NAVY
ncaa|158|e31937|Nebraska Cornhuskers|Nebraska|NEB
ncaa|2440|041e42|Nevada Wolf Pack|Nevada|NEV
ncaa|160|004990|New Hampshire Wildcats|New Hampshire|UNH
ncaa|2441|041e42|New Haven Chargers|New Haven|NHVN
ncaa|167|ba0c2f|New Mexico Lobos|New Mexico|UNM
ncaa|166|7e141b|New Mexico State Aggies|New Mexico State|New Mexico St|NMSU
ncaa|315|69207E|Niagara Purple Eagles|Niagara|NIA
ncaa|2447|C41230|Nicholls Colonels|Nicholls|NICH
ncaa|2450|0c8968|Norfolk State Spartans|Norfolk State|Norfolk St|NORF
ncaa|2453|663399|North Alabama Lions|North Alabama|UNA
ncaa|2448|0505aa|North Carolina A&T Aggies|North Carolina A&T|NC A&T|NCAT
ncaa|2428|880023|North Carolina Central Eagles|North Carolina Central|NC Central|NCCU
ncaa|153|7bafd4|North Carolina Tar Heels|North Carolina|UNC
ncaa|155|00A26B|North Dakota Fighting Hawks|North Dakota|UND
ncaa|2449|01402A|North Dakota State Bison|North Dakota State|N Dakota St|NDSU
ncaa|2454|004B8D|North Florida Ospreys|North Florida|UNF
ncaa|249|068f33|North Texas Mean Green|North Texas|UNT
ncaa|111|CC0001|Northeastern Huskies|Northeastern|NE
ncaa|2464|003976|Northern Arizona Lumberjacks|Northern Arizona|N Arizona|NAU
ncaa|2458|13558D|Northern Colorado Bears|Northern Colorado|N Colorado|UNCO
ncaa|2459|c8102e|Northern Illinois Huskies|Northern Illinois|N Illinois|NIU
ncaa|2460|473282|Northern Iowa Panthers|Northern Iowa|UNI
ncaa|94|ffc82e|Northern Kentucky Norse|Northern Kentucky|N Kentucky|NKU
ncaa|2466|492F91|Northwestern State Demons|Northwestern State|N'Western St|NWST
ncaa|77|492f92|Northwestern Wildcats|Northwestern|NU
ncaa|87|062340|Notre Dame Fighting Irish|Notre Dame|ND
ncaa|2473|04091c|Oakland Golden Grizzlies|Oakland|OAK
ncaa|195|154734|Ohio Bobcats|Ohio|OHIO
ncaa|194|ba0c2f|Ohio State Buckeyes|Ohio State|OSU
ncaa|201|990000|Oklahoma Sooners|Oklahoma|OU
ncaa|197|fe5c00|Oklahoma State Cowboys|Oklahoma State|Oklahoma St|OKST
ncaa|295|003768|Old Dominion Monarchs|Old Dominion|ODU
ncaa|145|13294b|Ole Miss Rebels|Ole Miss|MISS
ncaa|2437|e3193e|Omaha Mavericks|Omaha|OMA
ncaa|198|002462|Oral Roberts Golden Eagles|Oral Roberts|ORU
ncaa|2483|00934b|Oregon Ducks|Oregon|ORE
ncaa|204|dc4405|Oregon State Beavers|Oregon State|Oregon St|ORST
ncaa|279|F47820|Pacific Tigers|Pacific|PAC
ncaa|213|061440|Penn State Nittany Lions|Penn State|PSU
ncaa|219|082A74|Pennsylvania Quakers|Pennsylvania|Penn|PENN
ncaa|2492|003A72|Pepperdine Waves|Pepperdine|PEPP
ncaa|221|003594|Pittsburgh Panthers|Pittsburgh|Pitt|PITT
ncaa|2501|330072|Portland Pilots|Portland|PORT
ncaa|2502|00311e|Portland State Vikings|Portland State|Portland St|PRST
ncaa|2504|582c83|Prairie View A&M Panthers|Prairie View A&M|Prairie View|PV
ncaa|2506|194896|Presbyterian Blue Hose|Presbyterian|PRES
ncaa|163|000000|Princeton Tigers|Princeton|PRIN
ncaa|2507|000000|Providence Friars|Providence|PROV
ncaa|2509|ceb888|Purdue Boilermakers|Purdue|PUR
ncaa|2870|cfb991|Purdue Fort Wayne Mastodons|Purdue Fort Wayne|Purdue FW|PFW
ncaa|2511|192C66|Queens University Royals|Queens University|Queens|QUC
ncaa|2514|041B43|Quinnipiac Bobcats|Quinnipiac|QUIN
ncaa|2515|BC1515|Radford Highlanders|Radford|RAD
ncaa|227|091f3f|Rhode Island Rams|Rhode Island|URI
ncaa|242|00205b|Rice Owls|Rice|RICE
ncaa|257|9e0712|Richmond Spiders|Richmond|RICH
ncaa|2520|a80532|Rider Broncs|Rider|RID
ncaa|2523|00214D|Robert Morris Colonials|Robert Morris|RMU
ncaa|164|ce0e2d|Rutgers Scarlet Knights|Rutgers|RUTG
ncaa|2545|215732|SE Louisiana Lions|SE Louisiana|SELA
ncaa|2565|eb1c23|SIU Edwardsville Cougars|SIU Edwardsville|SIUE
ncaa|2567|a80000|SMU Mustangs|SMU
ncaa|16|00573C|Sacramento State Hornets|Sacramento State|Sacramento St|SAC
ncaa|2529|a40012|Sacred Heart Pioneers|Sacred Heart|SHU
ncaa|2603|9e1b32|Saint Joseph's Hawks|Saint Joseph's|JOES
ncaa|139|00539C|Saint Louis Billikens|Saint Louis|SLU
ncaa|2608|d80024|Saint Mary's Gaels|Saint Mary's|SMC
ncaa|2612|004CC2|Saint Peter's Peacocks|Saint Peter's|SPU
ncaa|2534|f56423|Sam Houston Bearkats|Sam Houston|SHSU
ncaa|2535|005485|Samford Bulldogs|Samford|SAM
ncaa|21|a6192e|San Diego State Aztecs|San Diego State|San Diego St|SDSU
ncaa|301|2f99d4|San Diego Toreros|San Diego|USD
ncaa|2539|005a36|San Francisco Dons|San Francisco|SF
ncaa|23|0038a8|San José State Spartans|San José State|San José St|SJSU
ncaa|2541|690b0b|Santa Clara Broncos|Santa Clara|SCU
ncaa|2547|BF2E1A|Seattle U Redhawks|Seattle U|SEA
ncaa|2550|0857B1|Seton Hall Pirates|Seton Hall|HALL
ncaa|2561|037961|Siena Saints|Siena|SIE
ncaa|6|00205b|South Alabama Jaguars|South Alabama|USA
ncaa|2579|73000a|South Carolina Gamecocks|South Carolina|SC
ncaa|2569|7d1315|South Carolina State Bulldogs|South Carolina State|SC State|SCST
ncaa|2908|008545|South Carolina Upstate Spartans|South Carolina Upstate|SC Upstate|UPST
ncaa|233|CD1241|South Dakota Coyotes|South Dakota|SDAK
ncaa|2571|0033a0|South Dakota State Jackrabbits|South Dakota State|S Dakota St|SDST
ncaa|58|006747|South Florida Bulls|South Florida|USF
ncaa|2546|c8102e|Southeast Missouri State Redhawks|Southeast Missouri State|SE Missouri|SEMO
ncaa|79|85283D|Southern Illinois Salukis|Southern Illinois|S Illinois|SIU
ncaa|88|334059|Southern Indiana Screaming Eagles|Southern Indiana|S Indiana|USI
ncaa|2582|004B97|Southern Jaguars|Southern|SOU
ncaa|2572|ffc72c|Southern Miss Golden Eagles|Southern Miss|USM
ncaa|253|c72026|Southern Utah Thunderbirds|Southern Utah|SUU
ncaa|179|70261D|St. Bonaventure Bonnies|St. Bonaventure|St Bonaventure|SBU
ncaa|2599|d10000|St. John's Red Storm|St. John's|St John's|SJU
ncaa|2900|000000|St. Thomas Tommies|St. Thomas|St Thomas|STMN
ncaa|24|8c1515|Stanford Cardinal|Stanford|STAN
ncaa|2617|393996|Stephen F. Austin Lumberjacks|Stephen F. Austin|SF Austin|SFA
ncaa|56|0a5640|Stetson Hatters|Stetson|STET
ncaa|284|000000|Stonehill Skyhawks|Stonehill|STO
ncaa|2619|990000|Stony Brook Seawolves|Stony Brook|STBK
ncaa|183|000e54|Syracuse Orange|Syracuse|SYR
ncaa|2628|4d1979|TCU Horned Frogs|TCU
ncaa|2627|000000|Tarleton State Texans|Tarleton State|Tarleton St|TAR
ncaa|218|a41e35|Temple Owls|Temple|TEM
ncaa|2634|171796|Tennessee State Tigers|Tennessee State|Tennessee St|TNST
ncaa|2635|5A4099|Tennessee Tech Golden Eagles|Tennessee Tech|TNTC
ncaa|2633|ff8200|Tennessee Volunteers|Tennessee|TENN
ncaa|245|500000|Texas A&M Aggies|Texas A&M|TA&M
ncaa|357|0067c5|Texas A&M-Corpus Christi Islanders|Texas A&M-Corpus Christi|Texas A&M-CC|AMCC
ncaa|251|af5c37|Texas Longhorns|Texas|TEX
ncaa|2640|860038|Texas Southern Tigers|Texas Southern|TXSO
ncaa|326|501214|Texas State Bobcats|Texas State|Texas St|TXST
ncaa|2641|da291c|Texas Tech Red Raiders|Texas Tech|TTU
ncaa|2643|7badd3|The Citadel Bulldogs|The Citadel|CIT
ncaa|2649|0b2240|Toledo Rockets|Toledo|TOL
ncaa|119|FFC229|Towson Tigers|Towson|TOW
ncaa|2653|862633|Troy Trojans|Troy|TROY
ncaa|2655|006747|Tulane Green Wave|Tulane|TULN
ncaa|202|003595|Tulsa Golden Hurricane|Tulsa|TLSA
ncaa|5|1a5632|UAB Blazers|UAB
ncaa|399|3D2777|UAlbany Great Danes|UAlbany|UALB
ncaa|302|002855|UC Davis Aggies|UC Davis|UCD
ncaa|300|002B5C|UC Irvine Anteaters|UC Irvine|UCI
ncaa|27|14234F|UC Riverside Highlanders|UC Riverside|UCR
ncaa|28|000000|UC San Diego Tritons|UC San Diego|UCSD
ncaa|2540|1e1840|UC Santa Barbara Gauchos|UC Santa Barbara|Santa Barbara|UCSB
ncaa|2116|000000|UCF Knights|UCF
ncaa|26|2774ae|UCLA Bruins|UCLA
ncaa|41|0c2340|UConn Huskies|UConn|CONN
ncaa|82|001e62|UIC Flames|UIC
ncaa|2433|840029|UL Monroe Warhawks|UL Monroe|ULM
ncaa|2378|000000|UMBC Retrievers|UMBC
ncaa|2349|00529C|UMass Lowell River Hawks|UMass Lowell|UML
ncaa|2427|003da5|UNC Asheville Bulldogs|UNC Asheville|UNCA
ncaa|2430|003559|UNC Greensboro Spartans|UNC Greensboro|UNCG
ncaa|350|00665e|UNC Wilmington Seahawks|UNC Wilmington|UNCW
ncaa|2439|cf0a2c|UNLV Rebels|UNLV
ncaa|30|9d2235|USC Trojans|USC
ncaa|250|004b7c|UT Arlington Mavericks|UT Arlington|UTA
ncaa|2630|FF6700|UT Martin Skyhawks|UT Martin|UTM
ncaa|292|dc6000|UT Rio Grande Valley Vaqueros|UT Rio Grande Valley|UT Rio Grande|RGV
ncaa|2638|ff8200|UTEP Miners|UTEP
ncaa|2636|0c2340|UTSA Roadrunners|UTSA
ncaa|328|0f2439|Utah State Aggies|Utah State|USU
ncaa|3101|000000|Utah Tech Trailblazers|Utah Tech|UTU
ncaa|254|be0000|Utah Utes|Utah|UTAH
ncaa|3084|004812|Utah Valley Wolverines|Utah Valley|UVU
ncaa|2670|ffaf00|VCU Rams|VCU
ncaa|2678|ae122a|VMI Keydets|VMI
ncaa|2674|794500|Valparaiso Beacons|Valparaiso|VAL
ncaa|238|000000|Vanderbilt Commodores|Vanderbilt|VAN
ncaa|261|154734|Vermont Catamounts|Vermont|UVM
ncaa|222|00205b|Villanova Wildcats|Villanova|VILL
ncaa|258|232d4b|Virginia Cavaliers|Virginia|UVA
ncaa|259|6a2c3e|Virginia Tech Hokies|Virginia Tech|VT
ncaa|2681|00483A|Wagner Seahawks|Wagner|WAG
ncaa|154|ceb888|Wake Forest Demon Deacons|Wake Forest|WAKE
ncaa|264|33006f|Washington Huskies|Washington|WASH
ncaa|265|a60f2d|Washington State Cougars|Washington State|Washington St|WSU
ncaa|2692|18005a|Weber State Wildcats|Weber State|Weber St|WEB
ncaa|2697|087dc2|West Florida Argonauts|West Florida|UWF
ncaa|2698|0033a1|West Georgia Wolves|West Georgia|WGA
ncaa|277|eaaa00|West Virginia Mountaineers|West Virginia|WVU
ncaa|2717|492F91|Western Carolina Catamounts|Western Carolina|W Carolina|WCU
ncaa|2710|4e1e8a|Western Illinois Leathernecks|Western Illinois|W Illinois|WIU
ncaa|98|e13a3e|Western Kentucky Hilltoppers|Western Kentucky|Western KY|WKU
ncaa|2711|532e1f|Western Michigan Broncos|Western Michigan|W Michigan|WMU
ncaa|2724|ffcd00|Wichita State Shockers|Wichita State|Wichita St|WICH
ncaa|2729|115740|William & Mary Tribe|William & Mary|W&M
ncaa|2737|9e0b0e|Winthrop Eagles|Winthrop|WIN
ncaa|275|a00000|Wisconsin Badgers|Wisconsin|WIS
ncaa|2747|533B22|Wofford Terriers|Wofford|WOF
ncaa|2750|cba052|Wright State Raiders|Wright State|Wright St|WRST
ncaa|2751|492f24|Wyoming Cowboys|Wyoming|WYO
ncaa|2752|21304e|Xavier Musketeers|Xavier|XAV
ncaa|43|004a81|Yale Bulldogs|Yale|YALE
ncaa|2754|E51935|Youngstown State Penguins|Youngstown State|Youngstown St|YSU
euro|https://media-cdn.incrowdsports.com/e33c6d1a-95ca-4dbc-b8cb-0201812104cc.png|24476d|LDLC ASVEL Villeurbanne|ASVEL|LDLC ASVEL|ASVEL Lyon-Villeurbanne|ASVEL Villeurbanne|Lyon Villeurbanne|ASVEL Lyon|ASVEL Villeurbanne Lyon|ASVEL Basket
euro|https://media-cdn.incrowdsports.com/35dfa503-e417-481f-963a-bdf6f013763e.png|7e3144|FC Barcelona|Barcelona|Barca
euro|https://media-cdn.cortextech.io/cbc49cb0-99ce-4462-bdb7-56983ee03cf4.png|34577b|Baskonia Vitoria-Gasteiz|Baskonia|Kosner Baskonia Vitoria-Gasteiz|Baskonia Vitoria|Vitoria Gasteiz|Saski Baskonia|Vitoria|Baskonia Vitoria Gasteiz
euro|https://media-cdn.incrowdsports.com/ccc34858-22b0-47dc-904c-9940b0a16ff3.png|24615a|ALBA Berlin|ALBA|Berlin
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjHHNTU0/07707827-9461-400d-8acc-355150011194.png|723d24|Besiktas Fuzul Istanbul|Besiktas|Besiktas Istanbul
euro|https://media-cdn.incrowdsports.com/1efae090-16e2-4963-ae47-4b94f249c244.png|24476d|Dubai Basketball|Dubai|Dubai BC
euro|https://media-cdn.incrowdsports.com/cbb1c3ad-03d5-426a-b5ef-2832a4eee484.png|7e3144|Hapoel IBI Tel Aviv|Hapoel Tel Aviv|Hapoel TLV|Hapoel
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjCgOCxM/a844756c-a58d-4666-93b8-48f7337bc79d.png|34577b|Anadolu Efes Istanbul|Anadolu Efes|Efes|Efes Istanbul|Anadolu Istanbul|Anadolu
euro|https://media-cdn.incrowdsports.com/371b0d9b-9250-4c09-bda7-0686cf024657.png|24615a|Real Madrid|Real|Real Madrid Baloncesto
euro|https://media-cdn.incrowdsports.com/89ed276a-2ba3-413f-8ea2-b3be209ca129.png|723d24|AS Monaco|Monaco
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjChWbHH/5c2f0ab6-f86a-4df0-b2f3-f9ab92f7267b.png|24476d|EA7 Emporio Armani Milan|Milan|Armani Olimpia Milan|Milano|Olimpia Milano|Olimpia Milan|EA7 Milan|EA7 Milano|Armani Milan
euro|https://media-cdn.incrowdsports.com/817b0e58-d595-4b09-ab0b-1e7cc26249ff.png|7e3144|FC Bayern Munich|Bayern|Bayern Munich|Bayern München|FC Bayern München
euro|https://media-cdn.incrowdsports.com/789423ac-3cdf-4b89-b11c-b458aa5f59a6.png|34577b|Olympiacos Piraeus|Olympiacos|Olympiakos|Olympiakos Piraeus
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjChWbHL/bc3e00b2-fea4-40be-a7ec-1e633129bde3.png|24615a|Valencia Basket|Valencia|Valencia Basket Club
euro|https://media-cdn.incrowdsports.com/e3dff28a-9ec6-4faf-9d96-ecbc68f75780.png|723d24|Panathinaikos AKTOR Athens|Panathinaikos|Panathinaikos Athens|Panathinaikos AKTOR|Panathinaikos BC
euro|https://media-cdn.incrowdsports.com/2681304e-77dd-4331-88b1-683078c0fb49.png|24476d|Partizan Mozzart Bet Belgrade|Partizan|Partizan Belgrade|Partizan Mozzart Bet|Partizan Belgrade Serbia
euro|https://media-cdn.incrowdsports.com/a033e5b3-0de7-48a3-98d9-d9a4b9df1f39.png|7e3144|Paris Basketball|Paris|Paris Basket
euro|https://media-cdn.incrowdsports.com/d2eef4a8-62df-4fdd-9076-276004268515.png|34577b|Crvena Zvezda Meridianbet Belgrade|Crvena Zvezda|Crvena|Crvena Zvezda Belgrade|Red Star|Red Star Belgrade|Crvena Zvezda Meridianbet
euro|https://media-cdn.cortextech.io/1b533342-78f5-4932-b714-a7d80b5826b5.png|24615a|Maccabi Playtika Tel Aviv|Maccabi|Maccabi Rapyd Tel Aviv|Maccabi Tel Aviv
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjCiezrk/aa39750a-6203-49ee-a87d-edd0c6f0397d.png|723d24|Fenerbahce Beko Istanbul|Fenerbahce|Fenerbahce Tarfin Istanbul|Fenerbahce Beko|Fenerbahce Istanbul
euro|https://media-cdn.cortextech.io/1dU3kpCqReRp93/1BSdBWIjCiezvk/a92d4c3b-9f9c-4163-8a10-bcf8fc15893e.png|24476d|Virtus Segafredo Bologna|Virtus|Virtus Bologna
euro|https://media-cdn.incrowdsports.com/0aa09358-3847-4c4e-b228-3582ee4e536d.png|7e3144|Zalgiris Kaunas|Zalgiris|Kaunas Zalgiris|Žalgiris Kaunas"""

    // ESPN college football uses the same school crest CDN as NCAA basketball.
    // Keep distinct membership and aliases so the sport is never inferred from one team.
    private const val football = """cfb|2000|592d82|Abilene Christian Wildcats|Abilene Christian|Abilene Chrstn|ACU
cfb|2001|000000|Adams State Grizzlies|Adams State|Adams St|ADSU
cfb|2003|000000|Adrian Bulldogs|Adrian|ADR
cfb|2005|003594|Air Force Falcons|Air Force|AF
cfb|2006|041e42|Akron Zips|Akron|AKR
cfb|2010|790000|Alabama A&M Bulldogs|Alabama A&M|AAMU
cfb|333|9e1b32|Alabama Crimson Tide|Alabama|ALA
cfb|2011|e9a900|Alabama State Hornets|Alabama State|Alabama St|ALST
cfb|2013|000000|Albany State Golden Rams|Albany State|Albany St|ABSU
cfb|2790|000000|Albion Britons|Albion|ALBI
cfb|2015|c82e48|Albright Lions|Albright|ALBR
cfb|2016|4b0058|Alcorn State Braves|Alcorn State|Alcorn St|ALCN
cfb|365|000000|Alfred Saxons|Alfred|ALFR
cfb|3162|000000|Alfred State Pioneers|Alfred State|Alfred St|AFST
cfb|2018|000000|Allegheny Gators|Allegheny|ALLG
cfb|2019|334059|Allen Yellow Jackets|Allen|ALNU
cfb|2800|000000|Alma Scots|Alma|ALMA
cfb|111674|334059|Alvernia Golden Wolves|Alvernia|ALVR
cfb|2022|000000|American International Yellow Jackets|American International|American Int'l|AIC
cfb|7|3f1f69|Amherst Mammoths|Amherst|AMH
cfb|2023|000000|Anderson (IN) Ravens|Anderson (IN)|ANIN
cfb|129469|334059|Anderson (SC) Trojans|Anderson (SC)|ANSC
cfb|134002|334059|Andrew Fighting Tigers|Andrew|ANDR
cfb|2025|000000|Angelo State Rams|Angelo State|Angelo St|AGSU
cfb|2026|000000|App State Mountaineers|App State|APP
cfb|3111|000000|Apprentice School Builders|Apprentice School|Apprentice|APPRE
cfb|108358|334059|Arizona Christian Firestorm|Arizona Christian|AZ Christian|AZCH
cfb|9|ffc627|Arizona State Sun Devils|Arizona State|Arizona St|ASU
cfb|12|cc0033|Arizona Wildcats|Arizona|ARIZ
cfb|124386|334059|Arkansas Baptist Buffaloes|Arkansas Baptist|Ark Baptist|ARBA
cfb|2028|000000|Arkansas Monticello Boll Weevils|Arkansas Monticello|UA Monticello|UAM
cfb|8|a32136|Arkansas Razorbacks|Arkansas|ARK
cfb|2032|cc092f|Arkansas State Red Wolves|Arkansas State|Arkansas St|ARST
cfb|2033|000000|Arkansas Tech Wonder Boys|Arkansas Tech|ARTE
cfb|2029|e0aa0f|Arkansas-Pine Bluff Golden Lions|Arkansas-Pine Bluff|AR-Pine Bluff|UAPB
cfb|349|000000|Army Black Knights|Army|ARMY
cfb|308|000000|Ashland Eagles|Ashland|ASH
cfb|2038|000000|Assumption Greyhounds|Assumption|ASP
cfb|2|002b5c|Auburn Tigers|Auburn|AUB
cfb|124|74233d|Augsburg Auggies|Augsburg|AUGS
cfb|2042|000000|Augustana (IL) Vikings|Augustana (IL)|AUGC
cfb|2043|000000|Augustana (SD) Vikings|Augustana (SD)|AUSD
cfb|2044|00549f|Aurora Spartans|Aurora|AUR
cfb|2045|000000|Austin 'Roos|Austin|AUS
cfb|2046|8e0b0b|Austin Peay Governors|Austin Peay|APSU
cfb|3178|000000|Ave Maria University Gyrenes|Ave Maria University|Ave Maria|AVE M
cfb|2047|012853|Averett Cougars|Averett|AVER
cfb|2048|000000|Avila University Eagles|Avila University|Avila|AVILA
cfb|2049|000000|Azusa Pacific Cougars|Azusa Pacific|APU
cfb|495|334059|BLUEFIELD Ramblin' Rams|BLUEFIELD|Bluefield|BLU
cfb|252|0047ba|BYU Cougars|BYU
cfb|488|000000|Baker University Baker|Baker University|Baker|BAK
cfb|188|000000|Baldwin Wallace Yellow Jackets|Baldwin Wallace|Baldwin Wall|BW
cfb|2050|ba0c2f|Ball State Cardinals|Ball State|BALL
cfb|122666|000000|Barton Bulldogs|Barton|BART
cfb|121|a51e36|Bates Bobcats|Bates|BATE
cfb|239|154734|Baylor Bears|Baylor|BAY
cfb|2056|215732|Belhaven Blazers|Belhaven|BELH
cfb|266|000000|Beloit Buccaneers|Beloit|BELO
cfb|132|000000|Bemidji State Beavers|Bemidji State|Bemidji St|BST
cfb|490|334059|Benedict Tigers|Benedict|BEN
cfb|2283|000000|Benedictine (IL) Eagles|Benedictine (IL)|Benedictine IL|BNIL
cfb|16111|334059|Benedictine College Ravens|Benedictine College|Bndctn Col|BENC
cfb|2060|000000|Bentley Falcons|Bentley|BENT
cfb|2757|00205b|Berry Vikings|Berry|BERR
cfb|492|000000|Bethany (KS) Swedes|Bethany (KS)|BYKS
cfb|2062|000000|Bethany (WV) Bison|Bethany (WV)|BCWV
cfb|2802|002d62|Bethel (MN) Royals|Bethel (MN)|BUMN
cfb|2064|000000|Bethel (TN) Wildcats|Bethel (TN)|BTTN
cfb|2065|7b1831|Bethune-Cookman Wildcats|Bethune-Cookman|Bethune|BCU
cfb|2069|000000|Black Hills State Yellow Jackets|Black Hills State|Black Hills St|BHSU
cfb|2071|000000|Bloomsburg Huskies|Bloomsburg|BBU
cfb|124180|334059|Bluefield State Big Blue|Bluefield State|Bluefield St|BLUS
cfb|2074|46166a|Bluffton Beavers|Bluffton|BLF
cfb|68|0033a0|Boise State Broncos|Boise State|Boise St|BOIS
cfb|103|8c2232|Boston College Eagles|Boston College|BC
cfb|340|ffffff|Bowdoin Polar Bears|Bowdoin|BOW
cfb|2075|000000|Bowie State Bulldogs|Bowie State|Bowie St|BOWE
cfb|189|fd5000|Bowling Green Falcons|Bowling Green|BGSU
cfb|2913|000000|Brevard Tornados|Brevard|BRE
cfb|2079|990022|Bridgewater Eagles|Bridgewater|BRI
cfb|18|bf2f38|Bridgewater State Bears|Bridgewater State|Bridgewater St|BRIS
cfb|2080|000000|British Columbia British Col|British Columbia|Britsh Col|BBM
cfb|2781|000000|Brockport Golden Eagles|Brockport|BRO
cfb|225|411e09|Brown Bears|Brown|BRWN
cfb|2803|000000|Bryant Bulldogs|Bryant|BRY
cfb|2083|000060|Bucknell Bison|Bucknell|BUCK
cfb|63|feba12|Buena Vista Beavers|Buena Vista|BVU
cfb|2084|005bbb|Buffalo Bulls|Buffalo|BUF
cfb|2085|000000|Buffalo State Bengals|Buffalo State|Buffalo St|BSU
cfb|2086|0d1361|Butler Bulldogs|Butler|BTLR
cfb|2570|000000|CSU Pueblo ThunderWolves|CSU Pueblo|CSUP
cfb|2094|3b2361|Cal Lutheran Kingsmen|Cal Lutheran|CLU
cfb|13|1E4D2B|Cal Poly Mustangs|Cal Poly|CP
cfb|2858|000000|California (PA) Vulcans|California (PA)|Cal (PA)|CAPA
cfb|25|041e42|California Golden Bears|California|CAL
cfb|129738|000000|Calvin Knights|Calvin|CALU
cfb|2097|000000|Campbell Fighting Camels|Campbell|CAM
cfb|2098|334059|Campbellsville Tigers|Campbellsville|CBVU
cfb|424|000000|Capital Comets|Capital|CAPU
cfb|2101|173a79|Carleton Knights|Carleton|CAR
cfb|2102|000000|Carnegie Mellon Tartans|Carnegie Mellon|Carn Mellon|CGMU
cfb|32|000000|Carroll (WI) Pioneers|Carroll (WI)|CRU
cfb|2105|f2682a|Carson Newman Eagles|Carson Newman|CN
cfb|2106|000000|Carthage Firebirds|Carthage|CCW
cfb|2963|000000|Case Western Reserve Spartans|Case Western Reserve|Case Western|CWRU
cfb|2107|0c233f|Catawba Indians|Catawba|CAT
cfb|2108|000000|Catholic Cardinals|Catholic|CATH
cfb|101442|000000|Centenary (LA) Gentlemen|Centenary (LA)|CTLA
cfb|2110|a7a9ac|Central Arkansas Bears|Central Arkansas|C Arkansas|CARK
cfb|2964|ea0029|Central College Dutch|Central College|Central Col|CNTC
cfb|2115|1B49A2|Central Connecticut Blue Devils|Central Connecticut|C Connecticut|CCSU
cfb|2860|000000|Central Methodist Eagles|Central Methodist|C Methodst|CDF
cfb|2117|4c0027|Central Michigan Chippewas|Central Michigan|C Michigan|CMU
cfb|2118|000000|Central Missouri Mules|Central Missouri|C Missouri|UCM
cfb|2122|000000|Central Oklahoma Bronchos|Central Oklahoma|C Oklahoma|UCO
cfb|2119|000000|Central State Marauders|Central State|Central St|CNSU
cfb|2120|000000|Central Washington Wildcats|Central Washington|C Washington|CWAU
cfb|2121|000000|Centre Colonels|Centre|CCO
cfb|2123|000000|Chadron State Eagles|Chadron State|Chadron St|CHAD
cfb|411|ab1d38|Chapman Panthers|Chapman|CHAP
cfb|2128|000000|Charleston (WV) Golden Eagles|Charleston (WV)|Charleston WV|UCWV
cfb|2127|2e3192|Charleston Southern Buccaneers|Charleston Southern|Charleston So|CHSO
cfb|2429|005035|Charlotte 49ers|Charlotte|CLT
cfb|3253|334059|Charlotte Saints|Charlotte|Faith NC|COLLE
cfb|236|00386b|Chattanooga Mocs|Chattanooga|UTC
cfb|80|000000|Chicago Maroons|Chicago|CHI
cfb|2130|334059|Chicago State Cougars|Chicago State|Chicago St|CHST
cfb|2804|000000|Chowan Hawks|Chowan|CWAN
cfb|3112|000000|Christopher Newport Captains|Christopher Newport|Chris Newport|CNU
cfb|2132|000000|Cincinnati Bearcats|Cincinnati|CIN
cfb|17|981a31|Claremont Mudd Scripps Stags|Claremont Mudd Scripps|Claremont-M-S|CMS
cfb|2134|000000|Clarion Golden Eagles|Clarion|CLRN
cfb|2805|000000|Clark Atlanta Panthers|Clark Atlanta|Clark (GA)|CKGA
cfb|228|f56600|Clemson Tigers|Clemson|CLEM
cfb|2557|000000|Coast Guard Bears|Coast Guard|USCG
cfb|324|006f71|Coastal Carolina Chanticleers|Coastal Carolina|Coastal|CCU
cfb|2141|881922|Coe Kohawks|Coe|COE
cfb|33|012778|Colby White Mules|Colby|CLBY
cfb|3210|334059|Cole College Jaguars|Cole College|Cole|COLE
cfb|2142|821019|Colgate Raiders|Colgate|COLG
cfb|108382|334059|College of Idaho Yotes|College of Idaho|Coll. of Idaho|COI
cfb|38|cfb87c|Colorado Buffaloes|Colorado|COLO
cfb|11|000000|Colorado Mesa Mavericks|Colorado Mesa|COMU
cfb|2146|000000|Colorado School of Mines Orediggers|Colorado School of Mines|Colorado Mines|CMIN
cfb|36|004c23|Colorado State Rams|Colorado State|Colorado St|CSU
cfb|171|7ba4db|Columbia Lions|Columbia|COLU
cfb|2148|000000|Concord Mountain Lions|Concord|CONC
cfb|2152|701d45|Concordia (MN) Cobbers|Concordia (MN)|CCMN
cfb|409|245699|Concordia (WI) Falcons|Concordia (WI)|CUW
cfb|2151|572a31|Concordia Chicago Cougars|Concordia Chicago|Concordia Chi|CUC
cfb|3066|000000|Concordia St. Paul Golden Bears|Concordia St. Paul|Concordia St P|CSP
cfb|507|334059|Concordia University Nebraska Clippers|Concordia University Nebraska|Cncrdia NE|CONCONE
cfb|2985|000000|Concordia-Michigan Cardinals|Concordia-Michigan|Cncrdia MI|CONCMI
cfb|2155|000000|Cornell (IA) Rams|Cornell (IA)|CNIA
cfb|172|b31b1b|Cornell Big Red|Cornell|COR
cfb|509|5c2f92|Crown Polars|Crown|CRWN
cfb|510|334059|Culver-Stockton College Wildcats|Culver-Stockton College|Culvr-Stck|CULVE
cfb|2161|334059|Cumberland (TN) Bulldogs|Cumberland (TN)|Cmbrlnd TN|CUMBTN
cfb|511|000000|Cumberlands Indians|Cumberlands|CMBS
cfb|40|65448b|Curry Colonels|Curry|CC
cfb|512|000000|Dakota State University Trojans|Dakota State University|Dakota St|DAKOT
cfb|513|334059|Dakota Wesleyan Tigers|Dakota Wesleyan|Dakota Wes|DWU
cfb|159|005730|Dartmouth Big Green|Dartmouth|DART
cfb|110254|334059|Davenport Panthers|Davenport|DVPT
cfb|2166|000000|Davidson Wildcats|Davidson|DAV
cfb|2168|004B8D|Dayton Flyers|Dayton|DAY
cfb|83|000000|DePauw Tigers|DePauw|DPU
cfb|110438|334059|Dean Bulldogs|Dean|DEAN
cfb|190|4e2d8a|Defiance College Yellow Jackets|Defiance College|Defiance|DEF
cfb|48|00539f|Delaware Blue Hens|Delaware|DEL
cfb|2169|009cdb|Delaware State Hornets|Delaware State|Delaware St|DSU
cfb|2808|004c23|Delaware Valley Aggies|Delaware Valley|Del Val|DVU
cfb|2170|00753e|Delta State Statesmen|Delta State|Delta St|DLST
cfb|2171|000000|Denison Big Red|Denison|DSN
cfb|2254|334059|Des Moines Vikings|Des Moines|Grand View|GRANDVIEW
cfb|2175|ed192d|Dickinson Red Devils|Dickinson|DKSN
cfb|316|000000|Dickinson State University Blue Hawks|Dickinson State University|Dicknsn St|DIC
cfb|2181|005596|Drake Bulldogs|Drake|DRKE
cfb|49|000000|Dubuque Spartans|Dubuque|DBQ
cfb|150|00539b|Duke Blue Devils|Duke|DUKE
cfb|2184|002D62|Duquesne Dukes|Duquesne|DUQ
cfb|2202|334059|EASTERN OREGON|Eastern Oregon|E Oregon|EOU
cfb|151|582c83|East Carolina Pirates|East Carolina|ECU
cfb|2191|000000|East Central Tigers|East Central|ECNU
cfb|2188|000000|East Stroudsburg Warriors|East Stroudsburg|E Stroudsburg|ESU
cfb|2193|002d61|East Tennessee State Buccaneers|East Tennessee State|ETSU
cfb|2837|000000|East Texas A&M Lions|East Texas A&M|ETAM
cfb|2194|002b44|East Texas Baptist Tigers|East Texas Baptist|E TX Baptist|ETBU
cfb|127954|334059|Eastern Eagles|Eastern|EU
cfb|2197|000000|Eastern Illinois Panthers|Eastern Illinois|E Illinois|EIU
cfb|2198|660819|Eastern Kentucky Colonels|Eastern Kentucky|E Kentucky|EKU
cfb|2199|006938|Eastern Michigan Eagles|Eastern Michigan|E Michigan|EMU
cfb|2201|000000|Eastern New Mexico Greyhounds|Eastern New Mexico|Eastern NM|ENMU
cfb|331|a10022|Eastern Washington Eagles|Eastern Washington|E Washington|EWU
cfb|2205|000000|Edinboro Fighting Scots|Edinboro|EDBR
cfb|2206|334059|Edward Waters Tigers|Edward Waters|EDW
cfb|122775|334059|Elgin Eagles|Elgin|JUDSON|JUDSO
cfb|2207|000000|Elizabeth City State Vikings|Elizabeth City State|Elizabeth City|ECSU
cfb|72|000000|Elmhurst Bluejays|Elmhurst|ELMH
cfb|2210|020303|Elon Phoenix|Elon|ELON
cfb|2213|1e376d|Emory & Henry Wasps|Emory & Henry|EHC
cfb|2214|000000|Emporia State Hornets|Emporia State|Emporia St|EMSU
cfb|452|000000|Endicott Gulls|Endicott|ENDC
cfb|101784|000000|Erskine Flying Fleet|Erskine|ERSK
cfb|101|960a2c|Eureka Red Devils|Eureka|ERKA
cfb|2865|334059|Evangel University Crusaders|Evangel University|Evangel|EVA
cfb|2221|003f87|FDU Florham Devils|FDU Florham|FDUF
cfb|2986|000000|Fairmont State Falcons|Fairmont State|Fairmont St|FMSU
cfb|2219|000000|Faulkner University Eagles|Faulkner University|Faulkner|FAULKNER
cfb|2220|000000|Fayetteville State Broncos|Fayetteville State|Fay'ville St|FAYU
cfb|2222|000000|Ferris State Bulldogs|Ferris State|Ferris St|FRST
cfb|366|000000|Ferrum Panthers|Ferrum|FC
cfb|2224|000000|Findlay Oilers|Findlay|UF
cfb|114|024d36|Fitchburg State Falcons|Fitchburg State|Fitchburg St|FBSU
cfb|50|F89728|Florida A&M Rattlers|Florida A&M|FAMU
cfb|2226|003366|Florida Atlantic Owls|Florida Atlantic|FAU
cfb|57|0021a5|Florida Gators|Florida|FLA
cfb|2229|091f3f|Florida International Panthers|Florida International|FIU
cfb|125762|334059|Florida Memorial Lions|Florida Memorial|FL Memorial|FMU
cfb|52|782f40|Florida State Seminoles|Florida State|Florida St|FSU
cfb|2230|830032|Fordham Rams|Fordham|FOR
cfb|2231|000000|Fort Hays Tigers|Fort Hays|FHSU
cfb|2237|000000|Fort Lewis Skyhawks|Fort Lewis|FLWC
cfb|2232|f9bd0a|Fort Valley State Wildcats|Fort Valley State|Fort Valley St|FVSU
cfb|2967|000000|Framingham State Rams|Framingham State|Framingham St|FRSU
cfb|2234|25377d|Franklin & Marshall Diplomats|Franklin & Marshall|Franklin Marsh|FMC
cfb|2233|1b295b|Franklin Grizzlies|Franklin|FRKL
cfb|112334|334059|Franklin Pierce Ravens|Franklin Pierce|Frnklin Pierce|FP
cfb|278|b1102b|Fresno State Bulldogs|Fresno State|Fresno St|FRES
cfb|527|334059|Friends University Friends|Friends University|Friends|FRIE
cfb|341|000000|Frostburg State Bobcats|Frostburg State|Frostburg St|FSTU
cfb|231|582c83|Furman Paladins|Furman|FUR
cfb|417|000000|Gallaudet Bison|Gallaudet|GLDT
cfb|367|000000|Gannon Golden Knights|Gannon|GANN
cfb|2241|c12535|Gardner-Webb Runnin' Bulldogs|Gardner-Webb|GWEB
cfb|2242|000000|Geneva Golden Tornadoes|Geneva|GEN
cfb|415|002d62|George Fox Bruins|George Fox|GFU
cfb|2244|016600|George Mason University Patriots|George Mason University|George Mason|GMU
cfb|2245|334059|Georgetown (KY) Tigers|Georgetown (KY)|Georgetown KY|GTKY
cfb|46|110E42|Georgetown Hoyas|Georgetown|GTWN
cfb|61|ba0c2f|Georgia Bulldogs|Georgia|UGA
cfb|290|041e42|Georgia Southern Eagles|Georgia Southern|GA Southern|GASO
cfb|2247|0039a6|Georgia State Panthers|Georgia State|Georgia St|GAST
cfb|59|b3a369|Georgia Tech Yellow Jackets|Georgia Tech|GT
cfb|2248|000000|Gettysburg Bullets|Gettysburg|GTYB
cfb|2249|000000|Glenville State Pioneers|Glenville State|Glenville St|GVLS
cfb|530|000000|Graceland University Graceland|Graceland University|Graceland|GRC
cfb|2755|ee8601|Grambling Tigers|Grambling|GRAM
cfb|125|000000|Grand Valley State Lakers|Grand Valley State|Grand Val St|GVSU
cfb|2256|000000|Greensboro Pride|Greensboro|GRNB
cfb|2257|f36917|Greenville Panthers|Greenville|GRNV
cfb|65|000000|Grinnell Pioneers|Grinnell|GRNL
cfb|146|000000|Grove City Wolverines|Grove City|GRO
cfb|2258|910028|Guilford Quakers|Guilford|GLFD
cfb|2968|000000|Gustavus Adolphus Golden Gusties|Gustavus Adolphus|Gustavus|GAC
cfb|348|062f87|Hamilton Continentals|Hamilton|HAM
cfb|162|98012e|Hamline Pipers|Hamline|HMLN
cfb|297|900028|Hampden Sydney Tigers|Hampden Sydney|HSC
cfb|2261|0067AC|Hampton Pirates|Hampton|HAMP
cfb|2262|0b486d|Hanover Panthers|Hanover|HNVR
cfb|2810|5b2d83|Hardin Simmons Cowboys|Hardin Simmons|HSU
cfb|2264|000000|Harding Bisons|Harding|HARD
cfb|173|000000|Hartwick Hawks|Hartwick|HRTW
cfb|108|990000|Harvard Crimson|Harvard|HARV
cfb|535|000000|Haskell Indian Nations Univ Jayhawks|Haskell Indian Nations Univ|Haskell|HASKELL
cfb|62|005737|Hawai'i Rainbow Warriors|Hawai'i|HAW
cfb|191|000000|Heidelberg Student Princes|Heidelberg|HDBG
cfb|2271|000000|Henderson State Reddies|Henderson State|Henderson St|HSTU
cfb|418|334059|Hendrix Warriors|Hendrix|HDX
cfb|125974|334059|Hilbert Hawks|Hilbert|HLBT
cfb|2273|000000|Hillsdale Chargers|Hillsdale|HLDL
cfb|2274|000000|Hiram Terriers|Hiram|HIRM
cfb|174|000000|Hobart Statesmen|Hobart|HBRT
cfb|108354|334059|Holland College Hurricanes|Holland College|HOL
cfb|107|582c83|Holy Cross Crusaders|Holy Cross|HC
cfb|2812|000000|Hope Flying Dutchmen|Hope|HOPE
cfb|2277|00539c|Houston Christian Huskies|Houston Christian|Hou Christian|HCU
cfb|248|c8102e|Houston Cougars|Houston|HOU
cfb|47|003a63|Howard Bison|Howard|HOW
cfb|2758|02215b|Howard Payne Yellow Jackets|Howard Payne|HWPU
cfb|2938|000000|Huntingdon Hawks|Huntingdon|HNTC
cfb|2280|004b44|Husson Eagles|Husson|HUSS
cfb|2291|000000|IU Pennsylvania Crimson Hawks|IU Pennsylvania|IU Penn|IUP
cfb|304|ef8c00|Idaho State Bengals|Idaho State|Idaho St|IDST
cfb|70|000000|Idaho Vandals|Idaho|IDHO
cfb|2286|000000|Illinois College Blueboys|Illinois College|Illinois Col|ILLC
cfb|356|ff5f05|Illinois Fighting Illini|Illinois|ILL
cfb|2287|CE1126|Illinois State Redbirds|Illinois State|Illinois St|ILST
cfb|306|000000|Illinois Wesleyan Titans|Illinois Wesleyan|IL Wesleyan|ILWU
cfb|2916|000000|Incarnate Word Cardinals|Incarnate Word|UIW
cfb|84|970310|Indiana Hoosiers|Indiana|IU
cfb|282|00669a|Indiana State Sycamores|Indiana State|Indiana St|INST
cfb|111756|334059|Indiana Wesleyan Wildcats|Indiana Wesleyan|INDWESLYAN|INWESL
cfb|2292|000000|Indianapolis Greyhounds|Indianapolis|INDY
cfb|2294|231f20|Iowa Hawkeyes|Iowa|IOWA
cfb|66|ae192d|Iowa State Cyclones|Iowa State|ISU
cfb|175|000000|Ithaca Bombers|Ithaca|ITH
cfb|2296|123297|Jackson State Tigers|Jackson State|Jackson St|JKST
cfb|55|cc0000|Jacksonville State Gamecocks|Jacksonville State|Jax State|JXST
cfb|256|450084|James Madison Dukes|James Madison|JMU
cfb|2939|000000|Jamestown Jimmies|Jamestown|UJ
cfb|2302|000000|John Carroll Blue Streaks|John Carroll|JCU
cfb|118|000000|Johns Hopkins Blue Jays|Johns Hopkins|JHU
cfb|2304|000000|Johnson C. Smith Golden Bulls|Johnson C. Smith|Johnson C Smth|JCSU
cfb|246|031832|Juniata Eagles|Juniata|JUN
cfb|126|000000|Kalamazoo Hornets|Kalamazoo|KALC
cfb|2305|0051ba|Kansas Jayhawks|Kansas|KU
cfb|2306|330a57|Kansas State Wildcats|Kansas State|Kansas St|KSU
cfb|547|000000|Kansas Wesleyan Ks Wesleyan|Kansas Wesleyan|KS Weslyan|KANSA
cfb|2871|092f56|Kean Cougars|Kean|KEAN
cfb|126110|334059|Keiser University Keiser|Keiser University|Keiser Univers|KEISER
cfb|338|fdbb30|Kennesaw State Owls|Kennesaw State|Kennesaw St|KENN
cfb|2309|002664|Kent State Golden Flashes|Kent State|KENT
cfb|3077|000000|Kentucky Christian Knights|Kentucky Christian|KCU|KYCHR
cfb|2310|000000|Kentucky State Thorobreds|Kentucky State|Kentucky St|KYSU
cfb|2316|000000|Kentucky Wesleyan Panthers|Kentucky Wesleyan|KY Wesleyan|KWC
cfb|96|0033a0|Kentucky Wildcats|Kentucky|UK
cfb|352|000000|Kenyon Owls|Kenyon|KNY
cfb|122774|334059|Keystone Giants|Keystone|KYSN
cfb|247|c41230|King's Monarchs|King's|KNGS
cfb|255|000000|Knox Prairie Fire|Knox|KNOX
cfb|2315|000000|Kutztown Golden Bears|Kutztown|KUTZ
cfb|99|461d76|LSU Tigers|LSU
cfb|2318|004812|La Verne Leopards|La Verne|ULV
cfb|548|000000|LaGrange Panthers|LaGrange|LGC
cfb|322|790000|Lafayette Leopards|Lafayette|LAF
cfb|437|000000|Lake Erie Storm|Lake Erie|LKER
cfb|262|000000|Lake Forest Foresters|Lake Forest|LFC
cfb|6353|334059|Lakeland Muskies|Lakeland|LKLD
cfb|2320|000000|Lamar Cardinals|Lamar|LAM
cfb|2323|000000|Lane College Dragons|Lane College|LANE
cfb|2324|334059|Langston Lions|Langston|LNGT
cfb|268|000000|Lawrence Vikings|Lawrence|LAW
cfb|388|003767|Lebanon Valley Flying Dutchmen|Lebanon Valley|LVC
cfb|2329|6c2b2a|Lehigh Mountain Hawks|Lehigh|LEH
cfb|2331|000000|Lenoir Rhyne Bears|Lenoir Rhyne|LENR
cfb|2333|f37737|Lewis & Clark River Otters|Lewis & Clark|LC
cfb|2335|0a254e|Liberty Flames|Liberty|LIB
cfb|124179|334059|Lincoln (CA) Oaklanders|Lincoln (CA)|LNCA
cfb|2876|000000|Lincoln (MO) Blue Tigers|Lincoln (MO)|LNMO
cfb|2339|000000|Lincoln (PA) Lions|Lincoln (PA)|LNPA
cfb|3209|334059|Lindenwood Belleville Lynx|Lindenwood Belleville|Lind Bellv|LINB
cfb|2815|000000|Lindenwood Lions|Lindenwood|LIN
cfb|2877|334059|Lindsey Wilson LINDSEY|Lindsey Wilson|LWU
cfb|203|46256a|Linfield Wildcats|Linfield|LINF
cfb|2940|000000|Livingstone Blue Bears|Livingstone|LIV
cfb|209|000000|Lock Haven Bald Eagles|Lock Haven|LHU
cfb|2341|334059|Long Island University Sharks|Long Island University|Long Island|LIU
cfb|263|452d7d|Loras Duhawks|Loras|LOR
cfb|2347|000000|Louisiana Christian Wildcats|Louisiana Christian|LA Christian|LCHR
cfb|309|ce181e|Louisiana Ragin' Cajuns|Louisiana|UL
cfb|2348|003087|Louisiana Tech Bulldogs|Louisiana Tech|LT
cfb|97|c9001f|Louisville Cardinals|Louisville|LOU
cfb|67|015a9c|Luther Norse|Luther|LUTH
cfb|2354|15283f|Lycoming Warriors|Lycoming|LYCO
cfb|101161|000000|Lyon Scots|Lyon|LYON
cfb|2770|000000|MANITOBA|Manitoba|MB
cfb|109|000000|MIT Engineers|MIT
cfb|2359|000000|Macalester Scots|Macalester|MAC
cfb|126146|334059|Madonna Crusaders|Madonna|MDNN
cfb|311|127dbe|Maine Black Bears|Maine|ME
cfb|274|000000|Maine Maritime Mariners|Maine Maritime|UMMA
cfb|2362|ddac14|Manchester Spartans|Manchester|MNCH
cfb|2365|000000|Mansfield Mountaineers|Mansfield|MNFD
cfb|2366|000000|Marian (IN) Knights|Marian (IN)|MUIN
cfb|317|000000|Marietta Pioneers|Marietta|MRTT
cfb|2368|e53730|Marist Red Foxes|Marist|MRST
cfb|2369|004b8d|Mars Hill Lions|Mars Hill|MHU
cfb|276|00b140|Marshall Thundering Herd|Marshall|MRSH
cfb|446|000000|Martin Luther Knights|Martin Luther|MLC
cfb|2371|492f92|Mary Hardin Baylor Crusaders|Mary Hardin Baylor|Mary Hardin|MHB
cfb|120|ce1126|Maryland Terrapins|Maryland|MD
cfb|2373|000000|Maryville (TN) Scots|Maryville (TN)|MCTN
cfb|110|212c62|Mass Maritime Buccaneers|Mass Maritime|MMT
cfb|113|881c1c|Massachusetts Minutemen|Massachusetts|UMass|MASS
cfb|561|000000|Mayville State Comets|Mayville State|Mayville St|MYSU
cfb|2700|00674d|McDaniel Green Terror|McDaniel|MCD
cfb|2816|000000|McKendree Bearcats|McKendree|MCK
cfb|241|98002e|McMurry War Hawks|McMurry|MCM
cfb|2377|00529C|McNeese Cowboys|McNeese|MCN
cfb|235|004991|Memphis Tigers|Memphis|MEM
cfb|2382|ff7f29|Mercer Bears|Mercer|MER
cfb|2383|000000|Merchant Marine Mariners|Merchant Marine|Merch Marine|MMA
cfb|2385|000000|Mercyhurst Lakers|Mercyhurst|MERC
cfb|2771|000000|Merrimack Warriors|Merrimack|MRMK
cfb|291|000000|Methodist Monarchs|Methodist|MU
cfb|193|c41230|Miami (OH) RedHawks|Miami (OH)|Miami OH|M-OH
cfb|2390|f47423|Miami Hurricanes|Miami|MIA
cfb|127|173f35|Michigan State Spartans|Michigan State|Michigan St|MSU
cfb|2392|000000|Michigan Tech Huskies|Michigan Tech|MTU
cfb|130|00274c|Michigan Wolverines|Michigan|MICH
cfb|2393|036eb7|Middle Tennessee Blue Raiders|Middle Tennessee|MTSU
cfb|2394|365a8a|Middlebury Panthers|Middlebury|MIDB
cfb|565|000000|Midland MIDLAND LUTHERAN|Midland|MIDL
cfb|2395|000000|Midwestern State Mustangs|Midwestern State|Midwestern St|MWSU
cfb|2396|000000|Miles Golden Bears|Miles|MILE
cfb|210|000000|Millersville Marauders|Millersville|MILL
cfb|74|000000|Millikin Big Blue|Millikin|MILK
cfb|2398|000000|Millsaps Majors|Millsaps|MLSP
cfb|134|000000|Minnesota Duluth Bulldogs|Minnesota Duluth|Minn Duluth|UMD
cfb|135|5e0a2f|Minnesota Golden Gophers|Minnesota|MINN
cfb|2399|8d191b|Minnesota Morris Cougars|Minnesota Morris|Minn Morris|MNMO
cfb|2817|000000|Minnesota St Moorhead Dragons|Minnesota St Moorhead|Minn Moorhead|MSUM
cfb|2364|000000|Minnesota State Mavericks|Minnesota State|Minnesota St|MNST
cfb|568|000000|Minot State Beavers|Minot State|Minot St|MINS
cfb|2969|000000|Misericordia Cougars|Misericordia|MISE
cfb|344|5d1725|Mississippi State Bulldogs|Mississippi State|Mississippi St|MSST
cfb|2400|005328|Mississippi Valley State Delta Devils|Mississippi Valley State|Miss Valley St|MVSU
cfb|2880|334059|Missouri Baptist Spartans|Missouri Baptist|Missouri Bapt|MOBU
cfb|2402|000000|Missouri S&T Miners|Missouri S&T|MS&T
cfb|2403|000000|Missouri Southern State Lions|Missouri Southern State|Missouri So St|MSSU
cfb|2623|5e0009|Missouri State Bears|Missouri State|Missouri St|MOST
cfb|142|f1b82d|Missouri Tigers|Missouri|MIZ
cfb|137|000000|Missouri Western Griffons|Missouri Western|MO Western|MOWE
cfb|2919|000000|Monmouth (IL) Fighting Scots|Monmouth (IL)|MNIL
cfb|2405|051844|Monmouth Hawks|Monmouth|MONM
cfb|134001|334059|Monroe (NY) Mustangs|Monroe (NY)|MONR
cfb|149|751D4A|Montana Grizzlies|Montana|MONT
cfb|147|00205c|Montana State Bobcats|Montana State|Montana St|MTST
cfb|2701|000000|Montana Western Bulldogs|Montana Western|MT Western|UMW
cfb|2818|c20f2f|Montclair State Red Hawks|Montclair State|Montclair|MCST
cfb|3100|000000|Monterrey Tech Borregos|Monterrey Tech|MITE
cfb|323|1f3361|Moravian Greyhounds|Moravian|MOR
cfb|2413|094FA3|Morehead State Eagles|Morehead State|Morehead St|MORE
cfb|60|000000|Morehouse Maroon Tigers|Morehouse|MRHO
cfb|2415|014786|Morgan State Bears|Morgan State|Morgan St|MORG
cfb|2416|000000|Morningside Chiefs|Morningside|MNGS
cfb|2419|002d5d|Mount St Joseph Lions|Mount St Joseph|Mt St Joseph|MSJ
cfb|426|000000|Mount Union Purple Raiders|Mount Union|Mt Union|UMU
cfb|2422|000000|Muhlenberg Mules|Muhlenberg|MUHL
cfb|93|002148|Murray State Racers|Murray State|Murray St|MUR
cfb|332|000000|Muskingum Fighting Muskies|Muskingum|MSK
cfb|152|cc0000|NC State Wolfpack|NC State|NCSU
cfb|2426|00225b|Navy Midshipmen|Navy|NAVY
cfb|158|e31937|Nebraska Cornhuskers|Nebraska|NEB
cfb|2438|000000|Nebraska Kearney Lopers|Nebraska Kearney|NE Kearney|NEBK
cfb|6845|334059|Nebraska Wesleyan Prairie Wolves|Nebraska Wesleyan|NE Wesleyan|NWU
cfb|2904|000000|Nelson (TX) Lions|Nelson (TX)|Nelson|NEL
cfb|2440|041e42|Nevada Wolf Pack|Nevada|NEV
cfb|111675|334059|New England Nor'easters|New England|UNE
cfb|160|004990|New Hampshire Wildcats|New Hampshire|UNH
cfb|2441|041e42|New Haven Chargers|New Haven|NHVN
cfb|2424|000000|New Mexico Highlands Cowboys|New Mexico Highlands|NM Highlands|NMHU
cfb|167|ba0c2f|New Mexico Lobos|New Mexico|UNM
cfb|166|7e141b|New Mexico State Aggies|New Mexico State|New Mexico St|NMSU
cfb|2444|d02030|Newberry Wolves|Newberry|NBRY
cfb|2447|C41230|Nicholls Colonels|Nicholls|NICH
cfb|2884|007b5f|Nichols Bison|Nichols|NICC
cfb|2450|0c8968|Norfolk State Spartans|Norfolk State|Norfolk St|NORF
cfb|2453|000000|North Alabama Lions|North Alabama|UNA
cfb|123086|334059|North American Stallions|North American|N American|NAMU
cfb|2448|0505aa|North Carolina A&T Aggies|North Carolina A&T|NC A&T|NCAT
cfb|2428|880023|North Carolina Central Eagles|North Carolina Central|NC Central|NCCU
cfb|153|7bafd4|North Carolina Tar Heels|North Carolina|UNC
cfb|286|000000|North Carolina Wesleyan Battling Bishops|North Carolina Wesleyan|NC Wesleyan|NCW
cfb|3071|000000|North Central (IL) Cardinals|North Central (IL)|N Central (IL)|NCC
cfb|155|00A26B|North Dakota Fighting Hawks|North Dakota|UND
cfb|2449|01402A|North Dakota State Bison|North Dakota State|N Dakota St|NDSU
cfb|2822|d91e39|North Greenville Trailblazers|North Greenville|N Greenville|NGU
cfb|75|000000|North Park Vikings|North Park|NPU
cfb|249|068f33|North Texas Mean Green|North Texas|UNT
cfb|196|000000|Northeastern State RiverHawks|Northeastern State|NE State|NESU
cfb|2464|003976|Northern Arizona Lumberjacks|Northern Arizona|N Arizona|NAU
cfb|2458|13558D|Northern Colorado Bears|Northern Colorado|N Colorado|UNCO
cfb|2459|c8102e|Northern Illinois Huskies|Northern Illinois|N Illinois|NIU
cfb|2460|473282|Northern Iowa Panthers|Northern Iowa|UNI
cfb|128|000000|Northern Michigan Wildcats|Northern Michigan|N Michigan|NMI
cfb|425|000000|Northern State Wolves|Northern State|Northern St|NSU
cfb|138|000000|Northwest Missouri State Bearcats|Northwest Missouri State|NW Missouri St|MWMO
cfb|583|000000|Northwestern (MN) Eagles|Northwestern (MN)|N'Western (MN)|UNW
cfb|2823|000000|Northwestern (OK) Rangers|Northwestern (OK)|N'Western (OK)|NWOK
cfb|2466|492F91|Northwestern State Demons|Northwestern State|N'Western St|NWST
cfb|77|492f92|Northwestern Wildcats|Northwestern|NU
cfb|2886|000000|Northwood Timberwolves|Northwood|NWD
cfb|2467|000000|Norwich Cadets|Norwich|NWCH
cfb|87|062340|Notre Dame Fighting Irish|Notre Dame|ND
cfb|391|000000|Oberlin Yeomen|Oberlin|OBE
cfb|195|154734|Ohio Bobcats|Ohio|OHIO
cfb|2477|000000|Ohio Dominican Panthers|Ohio Dominican|OHDU
cfb|427|000000|Ohio Northern Polar Bears|Ohio Northern|OHNU
cfb|194|ba0c2f|Ohio State Buckeyes|Ohio State|OSU
cfb|3161|000000|Ohio State Newark Titans|Ohio State Newark|Osunewark|OSU
cfb|2980|000000|Ohio Wesleyan Battling Bishops|Ohio Wesleyan|OWU
cfb|319|334059|Oklahoma Baptist Bison|Oklahoma Baptist|OK Baptist|OKBU
cfb|2824|000000|Oklahoma Panhandle Aggies|Oklahoma Panhandle|OK Panhandle|OPSU
cfb|201|990000|Oklahoma Sooners|Oklahoma|OU
cfb|197|fe5c00|Oklahoma State Cowboys|Oklahoma State|Oklahoma St|OKST
cfb|295|003768|Old Dominion Monarchs|Old Dominion|ODU
cfb|145|13294b|Ole Miss Rebels|Ole Miss|MISS
cfb|354|000000|Olivet Comets|Olivet|UOO
cfb|2483|00934b|Oregon Ducks|Oregon|ORE
cfb|204|dc4405|Oregon State Beavers|Oregon State|Oregon St|ORST
cfb|359|000000|Otterbein Cardinals|Otterbein|OTTB
cfb|2888|000000|Ouachita Baptist Tigers|Ouachita Baptist|Ouachita Bapt|OBU
cfb|2487|000000|Pace Setters|Pace|PACE
cfb|205|b4183a|Pacific (OR) Boxers|Pacific (OR)|PCOR
cfb|2486|ffc423|Pacific Lutheran Lutes|Pacific Lutheran|Pac Lutheran|PCLT
cfb|213|061440|Penn State Nittany Lions|Penn State|PSU
cfb|219|082A74|Pennsylvania Quakers|Pennsylvania|Penn|PENN
cfb|95|334059|Pikeville Bears|Pikeville|PIKEV
cfb|90|000000|Pittsburg State Gorillas|Pittsburg State|Pittsburg St|PTSU
cfb|221|003594|Pittsburgh Panthers|Pittsburgh|Pitt|PITT
cfb|2972|054e39|Plymouth State Panthers|Plymouth State|Plymouth St|PLYM
cfb|3179|334059|Point University Skyhawks|Point University|Point|POINT
cfb|2923|00549a|Pomona Pitzer Sagehens|Pomona Pitzer|POPI
cfb|2502|00311e|Portland State Vikings|Portland State|Portland St|PRST
cfb|126086|334059|Post Eagles|Post|POST
cfb|2504|582c83|Prairie View A&M Panthers|Prairie View A&M|Prairie View|PV
cfb|2506|194896|Presbyterian Blue Hose|Presbyterian|PRES
cfb|163|000000|Princeton Tigers|Princeton|PRIN
cfb|2508|680001|Puget Sound Loggers|Puget Sound|PUG
cfb|2509|ceb888|Purdue Boilermakers|Purdue|PUR
cfb|2825|000000|Quincy Hawks|Quincy|QUI
cfb|2516|fcdf12|Randolph Macon Yellow Jackets|Randolph Macon|RMC
cfb|29|751708|Redlands Bulldogs|Redlands|REDL
cfb|2890|334059|Reinhardt Eagles|Reinhardt|RHDT
cfb|2528|000000|Rensselaer Engineers|Rensselaer|RPI
cfb|227|091f3f|Rhode Island Rams|Rhode Island|URI
cfb|2519|000000|Rhodes Lynx|Rhodes|RHDS
cfb|242|00205b|Rice Owls|Rice|RICE
cfb|257|9e0712|Richmond Spiders|Richmond|RICH
cfb|2891|000000|Ripon Red Hawks|Ripon|RIP
cfb|2523|00214D|Robert Morris Colonials|Robert Morris|RMU
cfb|184|000000|Rochester (NY) Yellow Jackets|Rochester (NY)|URNY
cfb|2524|5a3f99|Rockford Regents|Rockford|RFU
cfb|599|000000|Roosevelt Lakers|Roosevelt|RSVT
cfb|127991|000000|Roosevelt Lakers|Roosevelt|RSVT
cfb|86|800000|Rose Hulman Fightin' Engineers|Rose Hulman|RHIT
cfb|2827|571b04|Rowan Profs|Rowan|ROW
cfb|164|ce0e2d|Rutgers Scarlet Knights|Rutgers|RUTG
cfb|2545|215732|SE Louisiana Lions|SE Louisiana|SELA
cfb|2567|a80000|SMU Mustangs|SMU
cfb|2782|000000|SUNY Cortland Red Dragons|SUNY Cortland|NYCL
cfb|3236|334059|SUNY Erie Kats|SUNY Erie|NYER
cfb|2951|000000|SUNY Maritime Privateers|SUNY Maritime|NYMT
cfb|3110|000000|SUNY Morrisville Mustangs|SUNY Morrisville|SUNY Morrisvle|NYMS
cfb|16|00573C|Sacramento State Hornets|Sacramento State|Sacramento St|SAC
cfb|2529|a40012|Sacred Heart Pioneers|Sacred Heart|SHU
cfb|129|000000|Saginaw Valley State Cardinals|Saginaw Valley State|Saginaw Valley|SVSU
cfb|2830|000000|Saint Anselm Hawks|Saint Anselm|SANS
cfb|2831|000000|Saint Francis (IN) Cougars|Saint Francis (IN)|St Francis IN|SFIN
cfb|2598|a20012|Saint Francis Red Flash|Saint Francis|SFPA
cfb|2600|ce153e|Saint John's (MN) Johnnies|Saint John's (MN)|St Johns (MN)|STJM
cfb|2614|000000|Saint Vincent Bearcats|Saint Vincent|SVC
cfb|2615|000000|Saint Xavier Cougars|Saint Xavier|STX
cfb|2532|8b0e04|Salisbury Sea Gulls|Salisbury|SAL
cfb|2776|000000|Salve Regina Seahawks|Salve Regina|SALV
cfb|2534|f56423|Sam Houston Bearkats|Sam Houston|SHSU
cfb|2535|005485|Samford Bulldogs|Samford|SAM
cfb|21|a6192e|San Diego State Aztecs|San Diego State|San Diego St|SDSU
cfb|301|2f99d4|San Diego Toreros|San Diego|USD
cfb|23|0038a8|San JosÃ© State Spartans|San JosÃ© State|San JosÃ© St|SJSU
cfb|2542|280298|Savannah State Tigers|Savannah State|Savannah St|SAV
cfb|611|000000|Seton Hill Griffins|Seton Hill|SEHI
cfb|2553|000000|Sewanee Tigers|Sewanee|SEWA
cfb|2551|000000|Shaw Bears|Shaw|SHAW
cfb|2828|000000|Shenandoah Hornets|Shenandoah|SHEN
cfb|2974|000000|Shepherd Rams|Shepherd|SHEP
cfb|2559|000000|Shippensburg Raiders|Shippensburg|SHIP
cfb|2560|000000|Shorter Hawks|Shorter|SHOU
cfb|2562|000000|Siena Heights Saints|Siena Heights|SHTU
cfb|129758|334059|Simpson (CA) Red Hawks|Simpson (CA)|SUCA
cfb|2564|b20838|Simpson (IA) Storm|Simpson (IA)|SCIA
cfb|2894|000000|Sioux Falls Cougars|Sioux Falls|SFU
cfb|215|000000|Slippery Rock The Rock|Slippery Rock|SRU
cfb|6|00205b|South Alabama Jaguars|South Alabama|USA
cfb|2579|73000a|South Carolina Gamecocks|South Carolina|SC
cfb|2569|7d1315|South Carolina State Bulldogs|South Carolina State|SC State|SCST
cfb|233|CD1241|South Dakota Coyotes|South Dakota|SDAK
cfb|613|000000|South Dakota Mines Hardrockers|South Dakota Mines|SD Mines|SDMT
cfb|2571|0033a0|South Dakota State Jackrabbits|South Dakota State|S Dakota St|SDST
cfb|58|006747|South Florida Bulls|South Florida|USF
cfb|2546|c8102e|Southeast Missouri State Redhawks|Southeast Missouri State|SE Missouri|SEMO
cfb|267|007dc3|Southeastern Fires|Southeastern|SEU
cfb|199|000000|Southeastern Oklahoma State Savage Storm|Southeastern Oklahoma State|SE Oklahoma St|SEOK
cfb|2568|000000|Southern Arkansas Muleriders|Southern Arkansas|S Arkansas|SAR
cfb|2583|000000|Southern Connecticut State Owls|Southern Connecticut State|S Conn St|SCTS
cfb|79|85283D|Southern Illinois Salukis|Southern Illinois|S Illinois|SIU
cfb|2582|004B97|Southern Jaguars|Southern|SOU
cfb|2572|ffc72c|Southern Miss Golden Eagles|Southern Miss|USM
cfb|200|000000|Southern Nazarene Crimson Storm|Southern Nazarene|S Nazarene|SNU
cfb|2584|334059|Southern Oregon Raiders|Southern Oregon|S Oregon|SOR
cfb|253|c72026|Southern Utah Thunderbirds|Southern Utah|SUU
cfb|2896|000000|Southern Virginia Knights|Southern Virginia|S Virginia|SOVA
cfb|2586|000000|Southwest Baptist Bearcats|Southwest Baptist|SW Baptist|SWBU
cfb|2587|000000|Southwest Minnesota State Mustangs|Southwest Minnesota State|SW Minn St|SWMS
cfb|616|000000|Southwestern (KS) Moundbuilders|Southwestern (KS)|SW Col (KS)|SWKS
cfb|2927|000000|Southwestern Oklahoma State Bulldogs|Southwestern Oklahoma State|SW Oklahoma St|SOSU
cfb|2588|000000|Southwestern U Pirates|Southwestern U|Southwestern|SWU
cfb|81|000000|Springfield Pride|Springfield|SPR
cfb|2591|000000|St. Ambrose Fighting Bees|St. Ambrose|St Ambrose|STAM
cfb|111610|334059|St. Andrews Knights|St. Andrews|St Andrews|STAU
cfb|2595|000000|St. Francis (IL) Fighting Saints|St. Francis (IL)|St Francis IL|SFIL
cfb|374|000000|St. John Fisher Cardinals|St. John Fisher|St John Fisher|STJF
cfb|2779|000000|St. Lawrence Saints|St. Lawrence|St Lawrence|USL
cfb|2832|000000|St. Norbert Green Knights|St. Norbert|St Norbert|STNC
cfb|133|000000|St. Olaf Oles|St. Olaf|St Olaf|OLAF
cfb|3254|334059|St. Petersburg Glory Eagles|St. Petersburg|U of Faith|UFFL
cfb|375|000000|St. Scholastica Saints|St. Scholastica|St Scholastica|CSS
cfb|2900|000000|St. Thomas Tommies|St. Thomas|St Thomas|STMN
cfb|24|8c1515|Stanford Cardinal|Stanford|STAN
cfb|2617|393996|Stephen F. Austin Lumberjacks|Stephen F. Austin|SF Austin|SFA
cfb|618|000000|Sterling STERLING KS|Sterling|STLG
cfb|56|0a5640|Stetson Hatters|Stetson|STET
cfb|471|005747|Stevenson Mustangs|Stevenson|STVS
cfb|284|000000|Stonehill Skyhawks|Stonehill|STO
cfb|2619|990000|Stony Brook Seawolves|Stony Brook|STBK
cfb|2834|000000|Sul Ross State Lobos|Sul Ross State|Sul Ross St|SRST
cfb|216|6b1a31|Susquehanna River Hawks|Susquehanna|SUSQ
cfb|183|000e54|Syracuse Orange|Syracuse|SYR
cfb|2628|4d1979|TCU Horned Frogs|TCU
cfb|2627|000000|Tarleton State Texans|Tarleton State|Tarleton St|TAR
cfb|620|000000|Taylor Trojans|Taylor|TLRU
cfb|218|a41e35|Temple Owls|Temple|TEM
cfb|2634|171796|Tennessee State Tigers|Tennessee State|Tennessee St|TNST
cfb|2635|5A4099|Tennessee Tech Golden Eagles|Tennessee Tech|TNTC
cfb|2633|ff8200|Tennessee Volunteers|Tennessee|TENN
cfb|245|500000|Texas A&M Aggies|Texas A&M|TA&M
cfb|2658|000000|Texas A&M-Kingsville Javelinas|Texas A&M-Kingsville|TAMU-Kingsvlle|TAMK
cfb|2637|334059|Texas College Steers|Texas College|TXCL
cfb|251|af5c37|Texas Longhorns|Texas|TEX
cfb|2639|fdbe10|Texas Lutheran Bulldogs|Texas Lutheran|TXLU
cfb|2640|860038|Texas Southern Tigers|Texas Southern|TXSO
cfb|326|501214|Texas State Bobcats|Texas State|Texas St|TXST
cfb|2641|da291c|Texas Tech Red Raiders|Texas Tech|TTU
cfb|2643|7badd3|The Citadel Bulldogs|The Citadel|CIT
cfb|2442|154c7d|The College of New Jersey Lions|The College of New Jersey|College of NJ|TCNJ
cfb|2644|000000|Thiel Tomcats|Thiel|THI
cfb|2646|000000|Thomas More Saints|Thomas More|TMOR
cfb|134000|334059|Thomas Night Hawks|Thomas|THO
cfb|2838|000000|Tiffin Dragons|Tiffin|TIFF
cfb|2649|0b2240|Toledo Rockets|Toledo|TOL
cfb|119|FFC229|Towson Tigers|Towson|TOW
cfb|2651|000000|Trine Thunder|Trine|TRNE
cfb|2977|032d58|Trinity (CT) Bantams|Trinity (CT)|TCCT
cfb|386|000000|Trinity (TX) Tigers|Trinity (TX)|TUTX
cfb|3214|334059|Trinity Bible Lions|Trinity Bible|TBIB
cfb|2653|862633|Troy Trojans|Troy|TROY
cfb|3237|334059|Troy Vikings|Troy|Hudson|HVCC
cfb|2654|000000|Truman State Bulldogs|Truman State|Truman St|TRST
cfb|112|3e8ede|Tufts Jumbos|Tufts|TUFT
cfb|2655|006747|Tulane Green Wave|Tulane|TULN
cfb|202|003595|Tulsa Golden Hurricane|Tulsa|TLSA
cfb|2839|f2682a|Tusculum Pioneers|Tusculum|TUSC
cfb|2657|000000|Tuskegee Golden Tigers|Tuskegee|TUSK
cfb|5|1a5632|UAB Blazers|UAB
cfb|399|3D2777|UAlbany Great Danes|UAlbany|UALB
cfb|302|002855|UC Davis Aggies|UC Davis|UCD
cfb|2116|000000|UCF Knights|UCF
cfb|26|2774ae|UCLA Bruins|UCLA
cfb|41|0c2340|UConn Huskies|UConn|CONN
cfb|2433|840029|UL Monroe Warhawks|UL Monroe|ULM
cfb|379|000000|UMass Dartmouth Corsairs|UMass Dartmouth|UMass Dartmth|MDAR
cfb|2882|000000|UNC Pembroke Braves|UNC Pembroke|UNCP
cfb|2439|cf0a2c|UNLV Rebels|UNLV
cfb|30|9d2235|USC Trojans|USC
cfb|2630|FF6700|UT Martin Skyhawks|UT Martin|UTM
cfb|110243|334059|UT Permian Basin Falcons|UT Permian Basin|UT Prmian Basn|UTPB
cfb|2638|ff8200|UTEP Miners|UTEP
cfb|2636|0c2340|UTSA Roadrunners|UTSA
cfb|2842|e30000|UVA Wise Cavaliers|UVA Wise|UVAW
cfb|237|762334|Union Garnet Chargers|Union|UNNY
cfb|559|000000|University of Mary Marauders|University of Mary|UMary|MARY
cfb|3212|334059|University of Mexico MEXICO U|University of Mexico|U of Mexico|UNAM
cfb|389|000000|Upper Iowa Peacocks|Upper Iowa|UIU
cfb|2667|98012e|Ursinus Bears|Ursinus|URSN
cfb|328|0f2439|Utah State Aggies|Utah State|USU
cfb|3101|000000|Utah Tech Trailblazers|Utah Tech|UTU
cfb|254|be0000|Utah Utes|Utah|UTAH
cfb|390|000000|Utica Pioneers|Utica|UTIC
cfb|2678|ae122a|VMI Keydets|VMI
cfb|2673|dd1a32|Valdosta State Blazers|Valdosta State|Valdosta St|VALD
cfb|628|000000|Valley City State Vikings|Valley City State|Valley City St|VCSU
cfb|2674|794500|Valparaiso Beacons|Valparaiso|VAL
cfb|238|000000|Vanderbilt Commodores|Vanderbilt|VAN
cfb|293|000000|Vermont State Castleton Spartans|Vermont State Castleton|VTSU Castleton|VTSC
cfb|222|00205b|Villanova Wildcats|Villanova|VILL
cfb|258|232d4b|Virginia Cavaliers|Virginia|UVA
cfb|2355|334059|Virginia Lynchburg Dragons|Virginia Lynchburg|VA Lynchburg|VUL
cfb|330|000000|Virginia State Trojans|Virginia State|Virginia St|VSU
cfb|259|6a2c3e|Virginia Tech Hokies|Virginia Tech|VT
cfb|2676|000000|Virginia Union Panthers|Virginia Union|VUU
cfb|2749|000000|WPI Engineers|WPI
cfb|2706|000000|WVU Tech Golden Bears|WVU Tech|WVUT
cfb|89|000000|Wabash Little Giants|Wabash|WAB
cfb|2681|00483A|Wagner Seahawks|Wagner|WAG
cfb|154|ceb888|Wake Forest Demon Deacons|Wake Forest|WAKE
cfb|3080|000000|Waldorf Warriors|Waldorf|WLDF
cfb|2682|000000|Walsh Cavaliers|Walsh|WLSH
cfb|2683|334059|Warner Royals|Warner|WRNR
cfb|2685|f5822b|Wartburg Knights|Wartburg|WTBG
cfb|2687|000000|Washburn Ichabods|Washburn|WSBN
cfb|2686|000000|Washington & Jefferson Presidents|Washington & Jefferson|Wash & Jeff|W&J
cfb|264|33006f|Washington Huskies|Washington|WASH
cfb|143|000000|Washington St. Louis Bears|Washington St. Louis|Wash St Louis|WUMO
cfb|265|a60f2d|Washington State Cougars|Washington State|Washington St|WSU
cfb|2688|000399|Washington and Lee Generals|Washington and Lee|Wash and Lee|W&L
cfb|630|334059|Wayland Baptist Pioneers|Wayland Baptist|Wylnd Baptist|WYBU
cfb|131|000000|Wayne State (MI) Warriors|Wayne State (MI)|Wayne St (MI)|WSMI
cfb|2844|000000|Wayne State (NE) Wildcats|Wayne State (NE)|Wayne St (NE)|WSNE
cfb|2845|000000|Waynesburg Yellow Jackets|Waynesburg|WAYN
cfb|2691|bf2f38|Webber International Warriors|Webber International|Webber Int'l|WINT
cfb|2692|18005a|Weber State Wildcats|Weber State|Weber St|WEB
cfb|336|d72121|Wesleyan (CT) Cardinals|Wesleyan (CT)|WSCT
cfb|2695|d31d33|West Alabama Tigers|West Alabama|UWA
cfb|223|000000|West Chester Golden Rams|West Chester|WCHT
cfb|110242|334059|West Florida Argonauts|West Florida|UWF
cfb|2698|0033a1|West Georgia Wolves|West Georgia|WGA
cfb|2699|000000|West Liberty Hilltoppers|West Liberty|WLU
cfb|3211|334059|West Memphis Crusaders|West Memphis|C of Faith|FAI
cfb|2704|000000|West Texas A&M Buffaloes|West Texas A&M|WTAM
cfb|277|eaaa00|West Virginia Mountaineers|West Virginia|WVU
cfb|2707|000000|West Virginia State Yellow Jackets|West Virginia State|W Virginia St|WVSU
cfb|455|000000|West Virginia Wesleyan Bobcats|West Virginia Wesleyan|WV Wesleyan|WVWC
cfb|2717|492F91|Western Carolina Catamounts|Western Carolina|W Carolina|WCU
cfb|2714|000000|Western Colorado Mountaineers|Western Colorado|W Colorado|WCOL
cfb|2843|002857|Western Connecticut State Wolves|Western Connecticut State|WestConn|WCSU
cfb|2710|4e1e8a|Western Illinois Leathernecks|Western Illinois|W Illinois|WIU
cfb|98|e13a3e|Western Kentucky Hilltoppers|Western Kentucky|Western KY|WKU
cfb|2711|532e1f|Western Michigan Broncos|Western Michigan|W Michigan|WMU
cfb|2702|000000|Western New England Golden Bears|Western New England|W New England|WNE
cfb|2703|000000|Western New Mexico Mustangs|Western New Mexico|Western NM|WNMU
cfb|2848|000000|Western Oregon Wolves|Western Oregon|West Oregon|WORU
cfb|2909|1b509e|Westfield State Owls|Westfield State|Westfield St|WFST
cfb|134087|334059|Westgate Christian Ravens|Westgate Christian|Westgate Chrst|WGCU
cfb|433|06496f|Westminster (MO) Blue Jays|Westminster (MO)|Westminster MO|WCMO
cfb|2849|000000|Westminster (PA) Titans|Westminster (PA)|Westminster PA|WCPA
cfb|396|000000|Wheaton (IL) Thunder|Wheaton (IL)|WCIL
cfb|112335|334059|Wheeling Cardinals|Wheeling|WHLG
cfb|2850|4a217b|Whittier Poets|Whittier|WHTR
cfb|2721|930036|Whitworth Pirates|Whitworth|WHIW
cfb|2725|0056ba|Widener Pride|Widener|WIDE
cfb|398|002856|Wilkes Colonels|Wilkes|WILK
cfb|2930|960a2c|Willamette Bearcats|Willamette|WLMT
cfb|2729|115740|William & Mary Tribe|William & Mary|W&M
cfb|2911|000000|William Jewell Cardinals|William Jewell|WJC
cfb|2970|000000|William Paterson Pioneers|William Paterson|Wm Paterson|WPU
cfb|2912|000000|William Penn Statesmen|William Penn|WPEN
cfb|129741|334059|William Woods Owls|William Woods|WLWD
cfb|2731|500082|Williams Ephs|Williams|WLM
cfb|3130|000000|Williamson Mechanics|Williamson|WMSN
cfb|2733|000000|Wilmington (OH) Fightin' Quakers|Wilmington (OH)|Wilmington OH|WCOH
cfb|351|182441|Wingate Bulldogs|Wingate|WINU
cfb|2851|000000|Winona State Warriors|Winona State|Winona St|WNST
cfb|2736|bb0100|Winston-Salem State Rams|Winston-Salem State|Winston-Salem|WSSU
cfb|275|a00000|Wisconsin Badgers|Wisconsin|WIS
cfb|2738|000000|Wisconsin Eau Claire Blugolds|Wisconsin Eau Claire|UW-Eau Claire|UWEC
cfb|2740|000000|Wisconsin La Crosse Eagles|Wisconsin La Crosse|UW-La Crosse|UWL
cfb|2741|006241|Wisconsin Lutheran Warriors|Wisconsin Lutheran|Wisc Lutheran|WLC
cfb|271|000000|Wisconsin Oshkosh Titans|Wisconsin Oshkosh|UW-Oshkosh|UWO
cfb|272|000000|Wisconsin Platteville Pioneers|Wisconsin Platteville|UW-Platteville|UWP
cfb|2723|000000|Wisconsin River Falls Falcons|Wisconsin River Falls|UW-River Falls|UWRF
cfb|2743|000000|Wisconsin Stevens Point Pointers|Wisconsin Stevens Point|UW-Stevens Pt|UWSP
cfb|2744|000000|Wisconsin Stout Blue Devils|Wisconsin Stout|UW-Stout|UWST
cfb|2745|000000|Wisconsin Whitewater Warhawks|Wisconsin Whitewater|UW-Whitewater|UWW
cfb|2746|000000|Wittenberg Tigers|Wittenberg|WITT
cfb|2747|533B23|Wofford Terriers|Wofford|WOF
cfb|2748|000000|Wooster Fighting Scots|Wooster|WOO
cfb|402|004b8e|Worcester State Lancers|Worcester State|Worcester St|WORC
cfb|2751|492f24|Wyoming Cowboys|Wyoming|WYO
cfb|43|004a81|Yale Bulldogs|Yale|YALE
cfb|2754|E51936|Youngstown State Penguins|Youngstown State|Youngstown St|YSU"""
}
