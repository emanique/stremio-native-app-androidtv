package com.stremio.mobile.server

import java.util.Locale
import kotlin.math.roundToLong

enum class SettingKind { BOOL, NUMBER, TEXT, PASSWORD, SELECT, READONLY }

enum class SettingUnit(val label: String, val bytes: Double? = null) {
    GIGABYTES("GB", 1024.0 * 1024 * 1024),
    MEGABYTES_PER_SECOND("MB/s", 1024.0 * 1024),
    MILLISECONDS("ms"),
    HOURS("h"),
}

data class ServerSettingField(
    val key: String,
    val label: String,
    val description: String,
    val kind: SettingKind,
    val unit: SettingUnit? = null,
    val options: List<Pair<Any?, String>> = emptyList(),
) {
    val title: String get() = if (unit == null) label else "$label (${unit.label})"

    /** The value as shown in the text field. */
    fun display(value: Any?): String = when {
        value == null -> ""
        unit?.bytes != null && value is Number -> {
            String.format(Locale.US, "%.1f", value.toDouble() / unit.bytes).removeSuffix(".0")
        }
        else -> value.toString()
    }

    /** The value to send to the server, or null when [text] is not valid. */
    fun parse(text: String): Any? {
        if (kind != SettingKind.NUMBER) return text
        val number = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        return (number * (unit?.bytes ?: 1.0)).roundToLong()
    }

    /** The server names some options instead of numbering them. */
    fun selectedOption(value: Any?): Any? {
        val name = value?.toString().orEmpty().lowercase().filter { it.isLetterOrDigit() }
        val hasPassword = "pw" in name || "password" in name
        return when (key) {
            "btEncryptionMode" -> when {
                value is Number -> value.toInt()
                name.startsWith("req") || name.startsWith("forc") -> 1
                name.startsWith("dis") -> 2
                else -> 0
            }
            "btProxyType" -> when {
                value is Number -> value.toInt()
                name.startsWith("socks4") -> 1
                name.startsWith("socks5") -> if (hasPassword) 3 else 2
                name.startsWith("http") -> if (hasPassword) 5 else 4
                else -> 0
            }
            else -> value
        }
    }
}

data class ServerSettingsSection(val title: String, val fields: List<ServerSettingField>)

/** Every server option, with the same texts as the web player and the Windows app. */
val SERVER_SETTINGS = listOf(
    ServerSettingsSection("Cache e reprodução", listOf(
        ServerSettingField(
            "cacheSize",
            "Tamanho da cache",
            "Espaço máximo em disco para os filmes descarregados. Acima disto, apaga os mais antigos (nunca os fixados). 0 = sem cache.",
            SettingKind.NUMBER,
            unit = SettingUnit.GIGABYTES,
        ),
        ServerSettingField(
            "proxyStreamsEnabled",
            "Proxy de streams",
            "Os links HTTP dos addons passam pelo servidor. Necessário para o web player tocar tudo.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "transcodeProfile",
            "Perfil de transcodificação",
            "Hardware que converte o vídeo para HLS quando o cliente não suporta o formato. VAAPI = GPU Intel do servidor.",
            SettingKind.SELECT,
        ),
        ServerSettingField(
            "seedingEnabled",
            "Partilhar (seeding)",
            "Envia aos outros peers as partes já descarregadas. Desligado poupa upload.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "centralSubsAuto",
            "Central Subtitle automático",
            "Quando um filme acaba de descarregar, o servidor faz a legenda em português a partir do áudio (Whisper + tradução local). Leva cerca de 25 min por filme. Desligado: só quando pede no Cache Config.",
            SettingKind.BOOL,
        ),
    )),
    ServerSettingsSection("Rede torrent", listOf(
        ServerSettingField(
            "btMaxConnections",
            "Máximo de ligações",
            "Quantos peers BitTorrent ao mesmo tempo. 35 = Normal, 200 = Rápido, 400 = Ultra rápido. Não limita os clientes da rede interna.",
            SettingKind.NUMBER,
        ),
        ServerSettingField(
            "btMinPeersForStable",
            "Peers para stream estável",
            "Número de peers a partir do qual o servidor considera o stream estável e deixa de procurar mais.",
            SettingKind.NUMBER,
        ),
        ServerSettingField(
            "btDownloadSpeedSoftLimit",
            "Velocidade em segundo plano",
            "Ao sair a meio de um filme ou episódio, o download continua a esta velocidade até ficar completo (só se foi visto mais de um minuto). Abranda enquanto se vê outro que ainda esteja a descarregar. 0 = pára ao sair.",
            SettingKind.NUMBER,
            unit = SettingUnit.MEGABYTES_PER_SECOND,
        ),
        ServerSettingField(
            "btDownloadSpeedHardLimit",
            "Limite máximo de download",
            "Velocidade máxima de download de todos os torrents juntos. 0 = sem limite.",
            SettingKind.NUMBER,
            unit = SettingUnit.MEGABYTES_PER_SECOND,
        ),
        ServerSettingField(
            "btHandshakeTimeout",
            "Tempo de ligação a um peer",
            "Quanto espera pela resposta de um peer novo antes de desistir dele.",
            SettingKind.NUMBER,
            unit = SettingUnit.MILLISECONDS,
        ),
        ServerSettingField(
            "btRequestTimeout",
            "Tempo de pedido de uma parte",
            "Quanto espera por uma parte do ficheiro antes de a pedir a outro peer.",
            SettingKind.NUMBER,
            unit = SettingUnit.MILLISECONDS,
        ),
        ServerSettingField(
            "btEnableDht",
            "DHT",
            "Encontra peers sem depender dos trackers. Recomendado ligado.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btEnablePex",
            "Troca de peers (PEX)",
            "Os peers ligados indicam outros peers. Recomendado ligado.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btEnableLsd",
            "Descoberta local (LSD)",
            "Procura peers na rede local (outros clientes torrent em casa).",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btEncryptionMode",
            "Encriptação",
            "Permitir aceita peers com e sem encriptação. Exigir pode esconder o tráfego do operador mas reduz peers.",
            SettingKind.SELECT,
            options = listOf(0 to "Permitir", 1 to "Exigir", 2 to "Desligar"),
        ),
        ServerSettingField(
            "btAnonymousMode",
            "Modo anónimo",
            "Não envia a identificação do cliente aos peers e trackers. Pode reduzir peers.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btAllowMultipleConnectionsPerIp",
            "Várias ligações por IP",
            "Aceita mais de um peer com o mesmo IP (útil atrás de NAT).",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btValidateHttpsTrackers",
            "Validar trackers HTTPS",
            "Verifica os certificados dos trackers HTTPS.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btSsrfMitigation",
            "Protecção SSRF",
            "Impede que trackers ou peers façam o servidor contactar endereços da rede interna.",
            SettingKind.BOOL,
        ),
    )),
    ServerSettingsSection("Trackers e descoberta de peers", listOf(
        ServerSettingField(
            "trackersSourceUrl",
            "URL da lista de trackers",
            "Lista pública de trackers (um por linha) que o servidor descarrega, testa e ordena pelos mais rápidos. Vazio = lista por defeito (ngosang trackers_best).",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "trackersMax",
            "Trackers a usar da lista",
            "Quantos dos trackers mais rápidos da lista são juntados a cada torrent. Mais trackers = mais peers, mas mais tráfego.",
            SettingKind.NUMBER,
        ),
        ServerSettingField(
            "trackersRefreshHours",
            "Actualização da lista",
            "De quantas em quantas horas a lista é descarregada e testada outra vez.",
            SettingKind.NUMBER,
            unit = SettingUnit.HOURS,
        ),
        ServerSettingField(
            "extraTrackers",
            "Trackers adicionais",
            "Trackers seus, separados por vírgula, juntados a todos os torrents além da lista.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "cachedTrackers",
            "Trackers em uso",
            "Os trackers da lista que estão a ser usados agora.",
            SettingKind.READONLY,
        ),
        ServerSettingField(
            "trackersLastUpdated",
            "Lista actualizada em",
            "Última vez que a lista foi descarregada e testada.",
            SettingKind.READONLY,
        ),
    )),
    ServerSettingsSection("Interfaces e portas", listOf(
        ServerSettingField(
            "btListenInterfaces",
            "Interfaces de escuta",
            "Endereços e portas onde o servidor recebe peers. Ex.: 0.0.0.0:42000-42010,[::]:42000-42010. Abra estas portas no router para mais peers.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "btOutgoingInterfaces",
            "Interfaces de saída",
            "Placa de rede usada para ligar aos peers (por ex. uma VPN). Vazio = automática.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "btOutgoingPort",
            "Porta de saída",
            "Primeira porta local usada para ligar aos peers. 0 = qualquer.",
            SettingKind.NUMBER,
        ),
        ServerSettingField(
            "btNumOutgoingPorts",
            "Número de portas de saída",
            "Quantas portas a partir da porta de saída. 0 = qualquer.",
            SettingKind.NUMBER,
        ),
    )),
    ServerSettingsSection("Proxy do torrent", listOf(
        ServerSettingField(
            "btProxyType",
            "Tipo de proxy",
            "Envia o tráfego torrent por um proxy. Nenhum = ligação directa.",
            SettingKind.SELECT,
            options = listOf(0 to "Nenhum", 1 to "SOCKS4", 2 to "SOCKS5", 3 to "SOCKS5 com palavra-passe", 4 to "HTTP", 5 to "HTTP com palavra-passe"),
        ),
        ServerSettingField(
            "btProxyHost",
            "Endereço do proxy",
            "Nome ou IP do proxy.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "btProxyPort",
            "Porta do proxy",
            "Porta do proxy.",
            SettingKind.NUMBER,
        ),
        ServerSettingField(
            "btProxyUsername",
            "Utilizador do proxy",
            "Só para os tipos com palavra-passe.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "btProxyPassword",
            "Palavra-passe do proxy",
            "Só para os tipos com palavra-passe. Fica guardada no servidor.",
            SettingKind.PASSWORD,
        ),
        ServerSettingField(
            "btProxyHostnames",
            "Resolver nomes no proxy",
            "Os nomes (trackers) são resolvidos pelo proxy e não pelo DNS local.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btProxyPeerConnections",
            "Peers pelo proxy",
            "As ligações aos peers também passam pelo proxy.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btProxyTrackerConnections",
            "Trackers pelo proxy",
            "Os pedidos aos trackers passam pelo proxy.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "btProxySendHostInConnect",
            "Enviar nome no CONNECT",
            "Para proxies HTTP: envia o nome em vez do IP no pedido CONNECT.",
            SettingKind.BOOL,
        ),
    )),
    ServerSettingsSection("Acesso remoto e actualizações", listOf(
        ServerSettingField(
            "remoteHttps",
            "Endpoint HTTPS (IP)",
            "IP usado no certificado *.stremio.rocks (o acesso https:12470 das TVs). Mudar só se o IP do servidor mudar.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "autoUpdateEnabled",
            "Actualizações automáticas",
            "Manter desligado: este servidor tem alterações locais que uma actualização apagaria.",
            SettingKind.BOOL,
        ),
        ServerSettingField(
            "updateChannel",
            "Canal de actualizações",
            "stable ou beta. Só conta se as actualizações automáticas estiverem ligadas.",
            SettingKind.TEXT,
        ),
        ServerSettingField(
            "updateCheckIntervalHours",
            "Intervalo de verificação",
            "De quantas em quantas horas procura actualizações.",
            SettingKind.NUMBER,
            unit = SettingUnit.HOURS,
        ),
    )),
    ServerSettingsSection("Informação (só leitura)", listOf(
        ServerSettingField(
            "serverVersion",
            "Versão do servidor",
            "Versão do programa do servidor.",
            SettingKind.READONLY,
        ),
        ServerSettingField(
            "appPath",
            "Programa",
            "Onde está o executável do servidor.",
            SettingKind.READONLY,
        ),
        ServerSettingField(
            "cacheRoot",
            "Pasta da cache",
            "Onde ficam os filmes, os .torrent e as legendas guardadas.",
            SettingKind.READONLY,
        ),
    )),
)
