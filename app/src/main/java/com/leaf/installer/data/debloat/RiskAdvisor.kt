package com.leaf.installer.data.debloat

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.webkit.WebView
import android.app.admin.DeviceAdminReceiver
import android.service.autofill.AutofillService
import android.service.notification.NotificationListenerService
import android.service.wallpaper.WallpaperService
import android.view.inputmethod.InputMethod

/**
 * Evalúa el riesgo REAL de quitar una app. Mezcla tres fuentes, de más a menos fiable:
 *
 * 1. Dinámica, leída de TU teléfono ahora mismo: launcher por defecto, teclado activo,
 *    app de SMS, marcador y WebView del sistema. Quitar cualquiera de estos deja el
 *    teléfono inutilizable, aunque en otro modelo sea una app inofensiva.
 * 2. Lista curada de paquetes conocidos (AOSP, Google, Samsung, Xiaomi, apps de terceros).
 * 3. Heurísticas: UID del sistema, proveedores de datos, overlays, apps persistentes.
 *
 * No es infalible: cuando no hay datos se marca "Sin datos" y se recomienda congelar
 * (reversible) antes que desinstalar.
 */
object RiskAdvisor {

    class Critical(val reasons: Map<String, String>)

    /** Lo que cada paquete puede hacer en el sistema, detectado en vivo (sirve para cualquier
     * fabricante, no solo los nombres que ya conocemos). */
    class Capabilities(
        val accessibility: Set<String>,
        val inputMethods: Set<String>,
        val deviceAdmins: Set<String>,
        val vpn: Set<String>,
        val notificationListeners: Set<String>,
        val autofill: Set<String>,
        val wallpapers: Set<String>
    )

    private fun servicePackages(pm: PackageManager, action: String): Set<String> = runCatching {
        pm.queryIntentServices(Intent(action), PackageManager.MATCH_DISABLED_COMPONENTS)
            .mapNotNullTo(HashSet()) { it.serviceInfo?.packageName }
    }.getOrDefault(emptySet())

    private fun receiverPackages(pm: PackageManager, action: String): Set<String> = runCatching {
        pm.queryBroadcastReceivers(Intent(action), PackageManager.MATCH_DISABLED_COMPONENTS)
            .mapNotNullTo(HashSet()) { it.activityInfo?.packageName }
    }.getOrDefault(emptySet())

    fun collectCapabilities(context: Context): Capabilities {
        val pm = context.packageManager
        return Capabilities(
            accessibility = servicePackages(pm, "android.accessibilityservice.AccessibilityService"),
            inputMethods = servicePackages(pm, InputMethod.SERVICE_INTERFACE),
            deviceAdmins = receiverPackages(pm, DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED),
            vpn = servicePackages(pm, "android.net.VpnService"),
            notificationListeners = servicePackages(pm, NotificationListenerService.SERVICE_INTERFACE),
            autofill = servicePackages(pm, AutofillService.SERVICE_INTERFACE),
            wallpapers = servicePackages(pm, WallpaperService.SERVICE_INTERFACE)
        )
    }

    fun collectCritical(context: Context): Critical {
        val pm = context.packageManager
        val map = linkedMapOf<String, String>()

        runCatching {
            val home = pm.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
            if (home != null && home != "android") map[home] = "Es tu launcher (pantalla de inicio) actual"
        }
        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')
                ?.takeIf { it.isNotBlank() }
                ?.let { map[it] = "Es tu teclado activo: sin él no podrás escribir" }
        }
        runCatching {
            Telephony.Sms.getDefaultSmsPackage(context)
                ?.let { map[it] = "Es tu app de SMS predeterminada" }
        }
        runCatching {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
                ?.let { map[it] = "Es tu app de llamadas predeterminada" }
        }
        runCatching {
            WebView.getCurrentWebViewPackage()?.packageName
                ?.let { map[it] = "Es el WebView del sistema: muchas apps lo usan para mostrar contenido" }
        }
        return Critical(map)
    }

    fun assess(ai: ApplicationInfo, isSystem: Boolean, critical: Critical, capabilities: Capabilities): Risk {
        val pkg = ai.packageName

        critical.reasons[pkg]?.let { return Risk(RiskLevel.UNSAFE, it) }

        if (!isSystem) {
            if (pkg in capabilities.accessibility || pkg in capabilities.deviceAdmins) {
                return Risk(RiskLevel.EXPERT, "App de usuario con permisos de accesibilidad o administrador del dispositivo: puede leer la pantalla o bloquear el teléfono")
            }
            return Risk(RiskLevel.SAFE, "App instalada por el usuario")
        }

        curated[pkg]?.let { return it }

        // Capacidad real del paquete, antes de rendirse con "sin datos"
        when (pkg) {
            in capabilities.deviceAdmins -> return Risk(RiskLevel.EXPERT, "Administrador del dispositivo: puede bloquear la pantalla o borrar datos")
            in capabilities.accessibility -> return Risk(RiskLevel.EXPERT, "Servicio de accesibilidad: puede leer o controlar lo que hay en pantalla")
            in capabilities.vpn -> return Risk(RiskLevel.EXPERT, "Puede enrutar tu tráfico de red como una VPN")
            in capabilities.inputMethods -> return Risk(RiskLevel.CAUTION, "Es un teclado instalado en el sistema")
            in capabilities.notificationListeners -> return Risk(RiskLevel.CAUTION, "Puede leer tus notificaciones")
            in capabilities.autofill -> return Risk(RiskLevel.CAUTION, "Servicio de autorrelleno: guarda o completa contraseñas")
            in capabilities.wallpapers -> return Risk(RiskLevel.SAFE, "Fondo de pantalla animado")
        }

        if (ai.uid in 0 until 10000) {
            return Risk(
                RiskLevel.UNSAFE,
                "Corre con el UID del sistema: forma parte del núcleo de Android o del fabricante"
            )
        }

        for ((prefix, risk) in prefixRules) {
            if (pkg.startsWith(prefix)) return risk
        }
        if (pkg.contains(".overlay") || pkg.endsWith(".rro") || pkg.contains(".rro.")) {
            return Risk(
                RiskLevel.EXPERT,
                "Overlay de recursos (tema o adaptación del fabricante): puede cambiar la apariencia o el comportamiento del sistema"
            )
        }
        if ((ai.flags and ApplicationInfo.FLAG_PERSISTENT) != 0) {
            return Risk(
                RiskLevel.EXPERT,
                "App persistente: el sistema la mantiene siempre en ejecución porque otras partes dependen de ella"
            )
        }
        if (pkg.startsWith("com.android.") || pkg.startsWith("android.")) {
            return Risk(RiskLevel.CAUTION, "Componente base de Android sin datos concretos: investiga antes de quitarla")
        }
        return Risk(
            RiskLevel.UNKNOWN,
            "App de sistema sin información. Prueba primero con Congelar (reversible)"
        )
    }



    private fun safe(reason: String) = Risk(RiskLevel.SAFE, reason)
    private fun caution(reason: String) = Risk(RiskLevel.CAUTION, reason)
    private fun expert(reason: String) = Risk(RiskLevel.EXPERT, reason)
    private fun unsafe(reason: String) = Risk(RiskLevel.UNSAFE, reason)

    private val prefixRules: List<Pair<String, Risk>> = listOf(
        "com.android.providers." to unsafe("Proveedor de datos del sistema (contactos, medios, ajustes, telefonía…): otras apps dependen de él"),
        "com.android.internal." to unsafe("Componente interno del sistema"),
        "com.android.networkstack" to unsafe("Pila de red: sin ella se rompe la conectividad"),
        "com.google.android.networkstack" to unsafe("Pila de red: sin ella se rompe la conectividad"),
        "com.android.systemui" to unsafe("Interfaz del sistema"),
        "com.android.cellbroadcast" to caution("Alertas de emergencia (algunos países las exigen)"),
        "com.android.server." to unsafe("Servicio del sistema"),
        "com.qualcomm." to expert("Componente del chipset Qualcomm: puede afectar a datos móviles, GPS o cámara"),
        "com.qti." to expert("Componente del chipset Qualcomm: puede afectar a datos móviles, GPS o cámara"),
        "com.mediatek." to expert("Componente del chipset MediaTek: puede afectar a datos móviles, GPS o cámara"),
        "vendor." to expert("Componente del fabricante del chip")
    )

    private val curated: Map<String, Risk> = mapOf(
        // ---- Núcleo de Android: no tocar
        "android" to unsafe("Núcleo de Android"),
        "com.android.shell" to unsafe("Es el usuario shell: sin él deja de funcionar ADB"),
        "com.android.phone" to unsafe("Teléfono y datos móviles"),
        "com.android.settings" to unsafe("Ajustes del sistema"),
        "com.android.permissioncontroller" to unsafe("Gestor de permisos"),
        "com.google.android.permissioncontroller" to unsafe("Gestor de permisos"),
        "com.android.keychain" to unsafe("Almacén de claves y certificados"),
        "com.android.externalstorage" to unsafe("Acceso al almacenamiento externo"),
        "com.android.server.telecom" to unsafe("Gestor de llamadas"),
        "com.android.location.fused" to unsafe("Proveedor de ubicación"),
        "com.android.inputdevice" to unsafe("Dispositivos de entrada"),
        "com.android.bluetooth" to expert("Bluetooth deja de funcionar"),
        "com.android.nfc" to expert("NFC y pagos sin contacto dejan de funcionar"),
        "com.android.incallui" to expert("Pantalla de llamadas"),
        "com.android.emergency" to expert("Información médica y de emergencia"),
        "com.android.packageinstaller" to expert("Instalador de apps del sistema"),
        "com.google.android.packageinstaller" to expert("Instalador de apps del sistema"),
        "com.android.documentsui" to expert("Selector de archivos del sistema: muchas apps lo usan"),
        "com.google.android.documentsui" to expert("Selector de archivos del sistema: muchas apps lo usan"),
        "com.android.inputmethod.latin" to expert("Teclado de AOSP"),
        "com.android.launcher3" to expert("Launcher de AOSP"),
        "com.android.storagemanager" to caution("Liberador de espacio del sistema"),
        "com.android.mtp" to caution("Transferencia de archivos por USB (MTP)"),
        "com.android.carrierconfig" to expert("Configuración del operador: datos móviles y llamadas por Wi-Fi"),
        "com.android.captiveportallogin" to caution("Inicio de sesión en redes Wi-Fi con portal"),
        "com.android.se" to caution("Elemento seguro (pagos NFC)"),
        "com.android.stk" to caution("Menú SIM del operador"),
        "com.android.wallpapercropper" to caution("Recorte de fondos de pantalla"),
        "com.android.deskclock" to caution("Reloj y alarmas"),
        "com.android.camera2" to caution("Cámara de AOSP"),
        "com.android.mms" to caution("Mensajes de AOSP"),

        // ---- AOSP prescindible
        "com.android.egg" to safe("Huevo de Pascua de Android"),
        "com.android.bips" to safe("Servicio de impresión predeterminado"),
        "com.android.printspooler" to safe("Cola de impresión"),
        "com.android.bookmarkprovider" to safe("Proveedor de marcadores"),
        "com.android.providers.partnerbookmarks" to safe("Marcadores preinstalados del fabricante"),
        "com.android.dreams.basic" to safe("Salvapantallas básico"),
        "com.android.dreams.phototable" to safe("Salvapantallas de fotos"),
        "com.android.wallpaper.livepicker" to safe("Selector de fondos animados"),
        "com.android.traceur" to safe("Trazas del sistema para desarrolladores"),
        "com.android.htmlviewer" to safe("Visor de archivos HTML"),
        "com.android.musicfx" to safe("Ecualizador básico"),
        "com.android.soundrecorder" to safe("Grabadora de sonido"),
        "com.android.calendar" to safe("Calendario de AOSP"),
        "com.android.email" to safe("Correo de AOSP"),
        "com.android.exchange" to safe("Sincronización Exchange de AOSP"),
        "com.android.calculator2" to safe("Calculadora de AOSP"),
        "com.android.gallery3d" to safe("Galería de AOSP"),
        "com.android.music" to safe("Reproductor de música de AOSP"),
        "com.android.quicksearchbox" to safe("Cuadro de búsqueda de AOSP"),
        "com.android.hotwordenrollment.okgoogle" to safe("Entrenamiento de \"Ok Google\""),
        "com.android.hotwordenrollment.xgoogle" to safe("Entrenamiento de \"Ok Google\""),

        // ---- Google
        "com.google.android.gms" to expert("Servicios de Google Play: notificaciones, inicio de sesión, mapas y muchísimas apps dependen de esto"),
        "com.google.android.gsf" to expert("Marco de servicios de Google"),
        "com.android.vending" to expert("Play Store: sin ella no hay instalaciones ni actualizaciones desde Play"),
        "com.google.android.setupwizard" to caution("Asistente de configuración inicial: quitarlo puede dar problemas tras restablecer el teléfono"),
        "com.google.android.googlequicksearchbox" to caution("Búsqueda y Asistente de Google; algunos launchers dependen de él"),
        "com.google.android.ext.services" to caution("Servicios extendidos de Android (sugerencias, notificaciones)"),
        "com.google.android.ext.shared" to caution("Servicios compartidos de Android"),
        "com.google.android.tts" to caution("Voz de Google: la usan TalkBack y Maps"),
        "com.google.android.syncadapters.contacts" to caution("Sincronización de contactos con Google"),
        "com.google.android.syncadapters.calendar" to caution("Sincronización de calendario con Google"),
        "com.google.android.apps.walletnfcrel" to caution("Google Wallet y pagos NFC"),
        "com.google.android.dialer" to caution("Teléfono de Google"),
        "com.google.android.contacts" to caution("Contactos de Google"),
        "com.google.android.apps.messaging" to caution("Mensajes de Google"),
        "com.google.android.inputmethod.latin" to caution("Gboard"),
        "com.google.android.deskclock" to caution("Reloj de Google"),
        "com.google.android.calendar" to safe("Calendario de Google"),
        "com.google.android.gm" to safe("Gmail"),
        "com.google.android.youtube" to safe("YouTube"),
        "com.google.android.apps.youtube.music" to safe("YouTube Music"),
        "com.google.android.apps.maps" to safe("Google Maps"),
        "com.google.android.apps.photos" to safe("Google Fotos"),
        "com.google.android.apps.docs" to safe("Google Drive"),
        "com.google.android.apps.magazines" to safe("Google Noticias"),
        "com.google.android.apps.podcasts" to safe("Google Podcasts"),
        "com.google.android.apps.tachyon" to safe("Google Meet / Duo"),
        "com.google.android.apps.nbu.files" to safe("Files de Google"),
        "com.google.android.apps.subscriptions.red" to safe("Google One"),
        "com.google.android.videos" to safe("Google TV / Películas"),
        "com.google.android.music" to safe("Google Play Música"),
        "com.google.android.keep" to safe("Google Keep"),
        "com.google.android.calculator" to safe("Calculadora de Google"),
        "com.google.android.projection.gearhead" to safe("Android Auto"),
        "com.google.android.feedback" to safe("Envío de comentarios a Google"),
        "com.google.android.onetimeinitializer" to safe("Inicialización única tras configurar el teléfono"),
        "com.google.android.partnersetup" to safe("Configuración de socios de Google"),
        "com.google.android.printservice.recommendation" to safe("Recomendaciones de impresoras"),
        "com.android.chrome" to caution("Chrome: si es tu único navegador, tendrás que instalar otro"),

        // ---- Samsung
        "com.samsung.android.bixby.agent" to safe("Bixby"),
        "com.samsung.android.bixby.service" to safe("Servicio de Bixby"),
        "com.samsung.android.bixbyvision.framework" to safe("Bixby Vision"),
        "com.samsung.android.app.spage" to safe("Samsung Free"),
        "com.samsung.android.game.gamehome" to safe("Game Launcher"),
        "com.samsung.android.game.gametools" to safe("Game Tools"),
        "com.samsung.android.game.gos" to expert("Game Optimizing Service: gestiona rendimiento y temperatura en juegos"),
        "com.samsung.android.arzone" to safe("AR Zone"),
        "com.samsung.android.aremoji" to safe("AR Emoji"),
        "com.samsung.android.ardrawing" to safe("AR Doodle"),
        "com.samsung.android.app.tips" to safe("Consejos de Samsung"),
        "com.samsung.android.stickercenter" to safe("Centro de stickers"),
        "com.samsung.android.themestore" to safe("Galaxy Themes"),
        "com.samsung.android.app.watchmanagerstub" to safe("Instalador de Galaxy Wearable"),
        "com.samsung.android.kidsinstaller" to safe("Samsung Kids"),
        "com.samsung.android.app.sharelive" to safe("Quick Share"),
        "com.sec.android.app.sbrowser" to safe("Samsung Internet"),
        "com.samsung.android.app.routines" to caution("Modos y rutinas"),
        "com.samsung.android.dialer" to caution("Teléfono de Samsung"),
        "com.samsung.android.messaging" to caution("Mensajes de Samsung"),
        "com.samsung.android.contacts" to caution("Contactos de Samsung"),
        "com.sec.android.app.clockpackage" to caution("Reloj de Samsung"),
        "com.sec.android.app.launcher" to expert("One UI Home (launcher de Samsung)"),

        // ---- Xiaomi / MIUI / HyperOS
        "com.miui.analytics" to safe("Telemetría de MIUI"),
        "com.miui.msa.global" to safe("Servicio de anuncios de MIUI"),
        "com.miui.systemAdSolution" to safe("Servicio de anuncios de MIUI"),
        "com.xiaomi.mipicks" to safe("GetApps (tienda de Xiaomi)"),
        "com.miui.bugreport" to safe("Informes de errores de MIUI"),
        "com.miui.hybrid" to safe("Servicios de apps rápidas"),
        "com.miui.videoplayer" to safe("Mi Video"),
        "com.miui.player" to safe("Mi Música"),
        "com.xiaomi.gamecenter.sdk.service" to safe("Servicio de juegos de Xiaomi"),
        "com.miui.yellowpage" to safe("Páginas amarillas de MIUI"),
        "com.miui.weather2" to safe("Clima de MIUI"),
        "com.miui.notes" to safe("Notas de MIUI"),
        "com.miui.cloudservice" to caution("Mi Cloud"),
        "com.miui.cloudbackup" to caution("Copia de seguridad en Mi Cloud"),
        "com.xiaomi.xmsf" to caution("Servicio de notificaciones push de Xiaomi"),
        "com.miui.gallery" to caution("Galería de MIUI"),
        "com.mi.android.globalFileexplorer" to caution("Gestor de archivos de MIUI"),
        "com.miui.securitycenter" to expert("Seguridad de MIUI: gestiona permisos, batería y autoinicio"),
        "com.miui.home" to expert("Launcher de MIUI"),
        "com.miui.daemon" to expert("Servicio de rendimiento y energía de MIUI"),

        // ---- Apps de terceros que suelen venir preinstaladas
        "com.facebook.katana" to safe("Facebook"),
        "com.facebook.orca" to safe("Messenger"),
        "com.facebook.appmanager" to safe("Facebook App Manager (instalador en segundo plano)"),
        "com.facebook.services" to safe("Servicios de Facebook"),
        "com.facebook.system" to safe("Servicios de Facebook"),
        "com.instagram.android" to safe("Instagram"),
        "com.netflix.mediaclient" to safe("Netflix"),
        "com.netflix.partner.activation" to safe("Activación de Netflix"),
        "com.spotify.music" to safe("Spotify"),
        "com.amazon.mShop.android.shopping" to safe("Amazon Shopping"),
        "com.amazon.appmanager" to safe("Amazon App Manager"),
        "com.linkedin.android" to safe("LinkedIn"),
        "com.microsoft.skydrive" to safe("OneDrive"),
        "com.microsoft.office.officehubrow" to safe("Microsoft Office"),
        "com.microsoft.office.word" to safe("Word"),
        "com.microsoft.office.excel" to safe("Excel"),
        "com.microsoft.office.powerpoint" to safe("PowerPoint"),
        "com.zhiliaoapp.musically" to safe("TikTok"),
        "com.disney.disneyplus" to safe("Disney+"),
        "com.touchtype.swiftkey" to caution("SwiftKey (teclado)"),

        // ---- Antes "sin datos": muy repartidas entre fabricantes
        "com.google.android.verifier" to safe("Comprueba la integridad de las apps instaladas (Play Protect)"),
        "com.google.android.marvin.talkback" to expert("TalkBack: lector de pantalla para accesibilidad"),
        "com.google.android.as" to caution("Android System Intelligence: funciones en el dispositivo (subtítulos, sugerencias)"),
        "com.google.android.apps.wellbeing" to safe("Bienestar digital"),
        "com.google.android.safetycore" to caution("Comprobaciones de seguridad del sistema"),
        "com.google.android.healthconnect.controller" to caution("Health Connect: comparte datos de salud entre apps"),
        "com.google.android.cellbroadcastreceiver" to caution("Alertas de emergencia"),
        "com.google.android.cellbroadcastservice" to caution("Alertas de emergencia"),
        "com.google.android.companiondevicemanager" to safe("Vinculación de relojes y accesorios"),
        "com.google.android.settings.intelligence" to safe("Búsqueda dentro de Ajustes"),
        "com.google.android.modulemetadata" to safe("Metadatos de módulos del sistema"),
        "com.android.providers.calendar" to unsafe("Proveedor de datos del calendario"),
        "com.android.providers.contacts" to unsafe("Proveedor de datos de contactos"),
        "com.android.providers.media" to unsafe("Proveedor de archivos multimedia: galería y música dependen de él"),
        "com.android.providers.downloads" to unsafe("Proveedor de descargas"),
        "com.android.providers.downloads.ui" to safe("Interfaz de la lista de descargas"),
        "com.android.certinstaller" to caution("Instalador de certificados"),
        "com.android.statementservice" to safe("Verifica enlaces entre tu app y su sitio web"),
        "com.android.wallpaperbackup" to safe("Copia de seguridad del fondo de pantalla"),
        "com.android.backupconfirm" to caution("Confirmación de copias de seguridad del sistema"),
        "com.android.credentialmanager" to caution("Gestor de contraseñas y llaves de acceso del sistema"),
        "com.android.safetycenter.resources" to safe("Recursos del Centro de seguridad"),
        "com.android.theme.chooser" to safe("Selector de tema del sistema"),
        "com.android.dynsystem" to expert("Instalación de sistemas dinámicos (modo de pruebas de Android)")
    )
}
