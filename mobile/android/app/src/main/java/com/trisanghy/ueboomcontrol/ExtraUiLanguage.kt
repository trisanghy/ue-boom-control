package com.trisanghy.ueboomcontrol

import java.util.Locale

/** Offline UI translations; never used to select a speaker firmware language. */
internal object ExtraUiLanguage {
    val choices=listOf("en" to "English","vi" to "Tiếng Việt","fr" to "Français","es" to "Español","de" to "Deutsch","ja" to "日本語","zh-Hans" to "简体中文")
    private val codes=choices.drop(2).map{it.first}
    private val rows="""Settings|Paramètres|Ajustes|Einstellungen|設定|设置
Language|Langue|Idioma|Sprache|言語|语言
App language|Langue de l’application|Idioma de la aplicación|App-Sprache|アプリの言語|应用语言
Speaker language|Langue de l’enceinte|Idioma del altavoz|Lautsprechersprache|スピーカーの言語|音箱语言
Current language|Langue actuelle|Idioma actual|Aktuelle Sprache|現在の言語|当前语言
Connection|Connexion|Conexión|Verbindung|接続|连接
Connect|Connecter|Conectar|Verbinden|接続する|连接
Connected|Connecté|Conectado|Verbunden|接続済み|已连接
Disconnected|Déconnecté|Desconectado|Getrennt|未接続|未连接
Not connected|Non connecté|Sin conexión|Nicht verbunden|未接続|未连接
Bluetooth ready|Bluetooth prêt|Bluetooth listo|Bluetooth bereit|Bluetooth 使用可能|蓝牙就绪
Bluetooth unavailable|Bluetooth indisponible|Bluetooth no disponible|Bluetooth nicht verfügbar|Bluetooth 利用不可|蓝牙不可用
Select speaker|Choisir une enceinte|Elegir altavoz|Lautsprecher auswählen|スピーカーを選択|选择音箱
No speaker selected|Aucune enceinte sélectionnée|Ningún altavoz seleccionado|Kein Lautsprecher ausgewählt|スピーカー未選択|未选择音箱
Not selected|Non sélectionné|Sin seleccionar|Nicht ausgewählt|未選択|未选择
Speaker information|Informations sur l’enceinte|Información del altavoz|Lautsprecherinformationen|スピーカー情報|音箱信息
Device information|Informations sur l’appareil|Información del dispositivo|Geräteinformationen|デバイス情報|设备信息
Speaker name|Nom de l’enceinte|Nombre del altavoz|Lautsprechername|スピーカー名|音箱名称
Name|Nom|Nombre|Name|名前|名称
Rename speaker|Renommer l’enceinte|Cambiar nombre del altavoz|Lautsprecher umbenennen|スピーカー名を変更|重命名音箱
Speaker controls|Commandes de l’enceinte|Controles del altavoz|Lautsprechersteuerung|スピーカー操作|音箱控制
Speaker appearance|Apparence de l’enceinte|Aspecto del altavoz|Lautsprecherdesign|スピーカーの外観|音箱外观
Speaker finish|Finition de l’enceinte|Acabado del altavoz|Lautsprecherdesign|スピーカーのカラー|音箱配色
Speaker image size|Taille de l’image de l’enceinte|Tamaño de imagen del altavoz|Lautsprecherbildgröße|スピーカー画像のサイズ|音箱图片大小
Color|Couleur|Color|Farbe|色|颜色
Model|Modèle|Modelo|Modell|モデル|型号
Firmware|Micrologiciel|Firmware|Firmware|ファームウェア|固件
Battery|Batterie|Batería|Akku|バッテリー|电池
Battery level|Niveau de batterie|Nivel de batería|Akkustand|バッテリー残量|电量
Battery management|Gestion de la batterie|Gestión de batería|Akkuverwaltung|バッテリー管理|电池管理
Battery voltage|Tension de la batterie|Voltaje de batería|Akkuspannung|バッテリー電圧|电池电压
Read battery|Lire la batterie|Leer batería|Akku abfragen|バッテリー残量を取得|读取电量
Speak battery level|Annoncer le niveau de batterie|Anunciar nivel de batería|Akkustand ansagen|バッテリー残量を読み上げる|语音播报电量
Auto-update battery|Actualiser automatiquement la batterie|Actualizar batería automáticamente|Akku automatisch aktualisieren|バッテリー残量を自動更新|自动更新电量
Charging|En charge|Cargando|Wird geladen|充電中|充电中
Volume|Volume|Volumen|Lautstärke|音量|音量
Speaker volume|Volume de l’enceinte|Volumen del altavoz|Lautsprecherlautstärke|スピーカー音量|音箱音量
Mac volume|Volume du Mac|Volumen del Mac|Mac-Lautstärke|Mac の音量|Mac 音量
Power on|Allumer|Encender|Einschalten|電源オン|开机
Power off|Éteindre|Apagar|Ausschalten|電源オフ|关机
On|Activé|Activado|Ein|オン|开启
Off|Désactivé|Desactivado|Aus|オフ|关闭
Unknown|Inconnu|Desconocido|Unbekannt|不明|未知
Unconfirmed|Non confirmé|Sin confirmar|Unbestätigt|未確認|未确认
Unavailable|Indisponible|No disponible|Nicht verfügbar|利用不可|不可用
Speaker EQ|Égaliseur de l’enceinte|Ecualizador del altavoz|Lautsprecher-EQ|スピーカー EQ|音箱均衡器
EQ preset|Préréglage EQ|Preajuste de EQ|EQ-Voreinstellung|EQ プリセット|均衡器预设
EQ name|Nom de l’EQ|Nombre del EQ|EQ-Name|EQ 名称|均衡器名称
Rename Custom|Renommer le profil personnalisé|Renombrar perfil personalizado|Benutzerprofil umbenennen|カスタム名を変更|重命名自定义配置
Save name|Enregistrer le nom|Guardar nombre|Namen speichern|名前を保存|保存名称
Save custom|Enregistrer le profil personnalisé|Guardar perfil personalizado|Benutzerprofil speichern|カスタム設定を保存|保存自定义配置
Read EQ preset|Lire le préréglage EQ|Leer preajuste de EQ|EQ-Voreinstellung lesen|EQ プリセットを取得|读取均衡器预设
Read five EQ bands|Lire les cinq bandes EQ|Leer cinco bandas de EQ|Fünf EQ-Bänder lesen|EQ の5バンドを取得|读取五段均衡器
Apply|Appliquer|Aplicar|Anwenden|適用|应用
Save|Enregistrer|Guardar|Speichern|保存|保存
Cancel|Annuler|Cancelar|Abbrechen|キャンセル|取消
Close|Fermer|Cerrar|Schließen|閉じる|关闭
Done|Terminé|Listo|Fertig|完了|完成
OK|OK|Aceptar|OK|OK|确定
Read|Lire|Leer|Lesen|読み取る|读取
Retry|Réessayer|Reintentar|Erneut versuchen|再試行|重试
Scan|Rechercher|Buscar|Suchen|スキャン|扫描
Stop|Arrêter|Detener|Stopp|停止|停止
Start|Démarrer|Iniciar|Starten|開始|开始
Hide|Masquer|Ocultar|Ausblenden|非表示|隐藏
Show|Afficher|Mostrar|Anzeigen|表示|显示
Copy|Copier|Copiar|Kopieren|コピー|复制
Delete|Supprimer|Eliminar|Löschen|削除|删除
Edit|Modifier|Editar|Bearbeiten|編集|编辑
Add|Ajouter|Añadir|Hinzufügen|追加|添加
Reset|Réinitialiser|Restablecer|Zurücksetzen|リセット|重置
Quick actions|Actions rapides|Acciones rápidas|Schnellaktionen|クイック操作|快捷操作
Quick controls|Commandes rapides|Controles rápidos|Schnellsteuerung|クイック操作|快捷控制
Auto-connect|Connexion automatique|Conexión automática|Automatisch verbinden|自動接続|自动连接
Launch at login|Lancer à la connexion|Iniciar al iniciar sesión|Bei Anmeldung starten|ログイン時に起動|登录时启动
Start hidden|Démarrer masqué|Iniciar oculto|Ausgeblendet starten|非表示で起動|隐藏启动
Power sounds|Sons de mise sous tension|Sonidos de encendido|Ein- und Ausschalttöne|電源音|开关机提示音
Speaker sounds|Sons de l’enceinte|Sonidos del altavoz|Lautsprechertöne|スピーカーの通知音|音箱提示音
Enable sounds|Activer les sons|Activar sonidos|Töne aktivieren|通知音を有効化|启用提示音
Disable sounds|Désactiver les sons|Desactivar sonidos|Töne deaktivieren|通知音を無効化|关闭提示音
Read sound state|Lire l’état des sons|Leer estado de sonidos|Tonstatus lesen|通知音の状態を取得|读取提示音状态
Test sound|Tester le son|Probar sonido|Ton testen|通知音をテスト|测试提示音
Schedules|Programmations|Horarios|Zeitpläne|スケジュール|定时任务
Add schedule|Ajouter une programmation|Añadir horario|Zeitplan hinzufügen|スケジュールを追加|添加定时任务
Edit schedule|Modifier la programmation|Editar horario|Zeitplan bearbeiten|スケジュールを編集|编辑定时任务
Delete schedule|Supprimer la programmation|Eliminar horario|Zeitplan löschen|スケジュールを削除|删除定时任务
Time|Heure|Hora|Uhrzeit|時刻|时间
Repeat|Répétition|Repetir|Wiederholen|繰り返し|重复
Once|Une fois|Una vez|Einmal|一度|一次
Daily|Tous les jours|Diario|Täglich|毎日|每天
Action|Action|Acción|Aktion|操作|操作
Save changes|Enregistrer les modifications|Guardar cambios|Änderungen speichern|変更を保存|保存更改
Advanced settings|Paramètres avancés|Ajustes avanzados|Erweiterte Einstellungen|詳細設定|高级设置
Diagnostics & permissions|Diagnostic et autorisations|Diagnóstico y permisos|Diagnose und Berechtigungen|診断と権限|诊断与权限
Diagnostic logging|Journal de diagnostic|Registro de diagnóstico|Diagnoseprotokoll|診断ログ|诊断日志
Media control|Commande multimédia|Control multimedia|Mediensteuerung|メディア操作|媒体控制
Sound and music|Son et musique|Sonido y música|Ton und Musik|サウンドと音楽|声音与音乐
Previous track|Titre précédent|Pista anterior|Vorheriger Titel|前の曲|上一曲
Next track|Titre suivant|Pista siguiente|Nächster Titel|次の曲|下一曲
Play / Pause|Lecture / Pause|Reproducir / Pausar|Wiedergabe / Pause|再生 / 一時停止|播放 / 暂停
Playback position|Position de lecture|Posición de reproducción|Wiedergabeposition|再生位置|播放进度
No track|Aucun titre|Sin pista|Kein Titel|曲なし|无曲目
Paired devices|Appareils associés|Dispositivos vinculados|Gekoppelte Geräte|ペアリング済みデバイス|已配对设备
About|À propos|Acerca de|Über|アプリ情報|关于
Website|Site web|Sitio web|Webseite|ウェブサイト|网站
App update|Mise à jour de l’application|Actualización de la aplicación|App-Update|アプリの更新|应用更新
Check for updates|Rechercher les mises à jour|Buscar actualizaciones|Nach Updates suchen|アップデートを確認|检查更新
Current version|Version actuelle|Versión actual|Aktuelle Version|現在のバージョン|当前版本
Full screen|Plein écran|Pantalla completa|Vollbild|全画面|全屏
Tap haptics|Retour haptique|Respuesta háptica|Haptisches Feedback|触覚フィードバック|触觉反馈
No photo|Aucune photo|Sin foto|Kein Foto|写真なし|无照片
Read speaker information|Lire les informations de l’enceinte|Leer información del altavoz|Lautsprecherinformationen lesen|スピーカー情報を取得|读取音箱信息
Speaker language unavailable|Langue de l’enceinte indisponible|Idioma del altavoz no disponible|Lautsprechersprache nicht verfügbar|スピーカー言語を取得できません|无法读取音箱语言
Speaker connected.|Enceinte connectée.|Altavoz conectado.|Lautsprecher verbunden.|スピーカーに接続しました。|音箱已连接。
Speaker disconnected.|Enceinte déconnectée.|Altavoz desconectado.|Lautsprecher getrennt.|スピーカーとの接続が切れました。|音箱已断开。
Connect the speaker before testing.|Connectez l’enceinte avant le test.|Conecta el altavoz antes de probar.|Lautsprecher vor dem Test verbinden.|テスト前にスピーカーを接続してください。|测试前请连接音箱。
Grant Bluetooth permission first.|Autorisez d’abord le Bluetooth.|Concede primero permiso de Bluetooth.|Zuerst Bluetooth-Berechtigung erteilen.|先に Bluetooth の権限を許可してください。|请先授予蓝牙权限。
Not verified|Non vérifié|Sin verificar|Nicht verifiziert|未確認|未验证
BLE verified|BLE vérifié|BLE verificado|BLE verifiziert|BLE 確認済み|BLE 已验证
UI screenshot · CI sample data|Capture d’écran · données CI fictives|Captura · datos de ejemplo de CI|Screenshot · CI-Beispieldaten|画面キャプチャ · CI サンプルデータ|界面截图 · CI 示例数据
Not identified|Non identifié|Sin identificar|Nicht identifiziert|未識別|未识别
Compatible speakers|Enceintes compatibles|Altavoces compatibles|Kompatible Lautsprecher|対応スピーカー|兼容音箱
Change appearance|Modifier l’apparence|Cambiar aspecto|Design ändern|外観を変更|更改外观
Artwork matched to speaker color|Image assortie à la couleur de l’enceinte|Imagen del color del altavoz|Bild passend zur Lautsprecherfarbe|スピーカーの色に合わせた画像|与音箱颜色匹配的图片
Hide status and navigation bars|Masquer les barres système|Ocultar barras del sistema|Status- und Navigationsleisten ausblenden|システムバーを非表示|隐藏状态栏和导航栏
Spectrum (experimental)|Spectre (expérimental)|Espectro (experimental)|Spektrum (experimentell)|スペクトル（実験的）|频谱（实验功能）
Spectrum style|Style du spectre|Estilo del espectro|Spektrumstil|スペクトルのスタイル|频谱样式
Album artwork background|Fond avec pochette d’album|Fondo con portada|Albumcover als Hintergrund|アルバムアートの背景|专辑封面背景
Blur current cover; disable to use speaker color|Flouter la pochette ; désactiver pour utiliser la couleur de l’enceinte|Difuminar portada; desactivar para usar el color del altavoz|Cover weichzeichnen; deaktivieren für Lautsprecherfarbe|カバーをぼかす・オフでスピーカー色を使用|模糊封面；关闭后使用音箱颜色
Swap microphone and power buttons|Permuter les boutons micro et marche|Intercambiar botones de micrófono y encendido|Mikrofon- und Einschalttaste tauschen|マイクと電源ボタンを入れ替える|交换麦克风和电源按钮
Power and microphone button size|Taille des boutons marche et micro|Tamaño de botones de encendido y micrófono|Größe der Ein- und Mikrofontasten|電源とマイクボタンのサイズ|电源和麦克风按钮大小
Button size|Taille des boutons|Tamaño de botones|Tastengröße|ボタンのサイズ|按钮大小
Announce battery at 15%|Annoncer la batterie à 15 %|Anunciar batería al 15 %|Akkustand bei 15 % ansagen|残量15%で読み上げ|电量15%时播报
Auto power off when music stops|Arrêt automatique à la fin de la musique|Apagado automático al detener la música|Automatisch ausschalten, wenn Musik stoppt|音楽停止時に自動電源オフ|音乐停止时自动关机
Only while the app is open|Uniquement lorsque l’application est ouverte|Solo con la aplicación abierta|Nur bei geöffneter App|アプリ起動中のみ|仅应用打开时
Never auto power off|Ne jamais éteindre automatiquement|Nunca apagar automáticamente|Nie automatisch ausschalten|自動電源オフなし|从不自动关机
Allow background schedules|Autoriser les programmations en arrière-plan|Permitir horarios en segundo plano|Zeitpläne im Hintergrund erlauben|バックグラウンドのスケジュールを許可|允许后台定时任务
Android battery and alarm permissions|Autorisations de batterie et d’alarmes Android|Permisos de batería y alarmas de Android|Android-Akku- und Alarmberechtigungen|Android のバッテリーとアラーム権限|Android 电池和闹钟权限
Background permissions|Autorisations en arrière-plan|Permisos en segundo plano|Hintergrundberechtigungen|バックグラウンド権限|后台权限
Disable battery optimization|Désactiver l’optimisation de la batterie|Desactivar optimización de batería|Akkuoptimierung deaktivieren|バッテリー最適化を無効にする|关闭电池优化
Allow exact alarms|Autoriser les alarmes exactes|Permitir alarmas exactas|Exakte Alarme erlauben|正確なアラームを許可|允许精确闹钟
Android already supports exact alarms.|Android prend déjà en charge les alarmes exactes.|Android ya admite alarmas exactas.|Android unterstützt bereits exakte Alarme.|Android は正確なアラームに対応済みです。|Android 已支持精确闹钟。
Chart, voltage and battery life|Graphique, tension et autonomie|Gráfico, voltaje y autonomía|Diagramm, Spannung und Akkulaufzeit|グラフ・電圧・駆動時間|图表、电压和续航
Connect a speaker first.|Connectez d’abord une enceinte.|Conecta un altavoz primero.|Zuerst einen Lautsprecher verbinden.|先にスピーカーを接続してください。|请先连接音箱。
App permissions|Autorisations de l’application|Permisos de la aplicación|App-Berechtigungen|アプリの権限|应用权限
Open BOOM Control app info|Ouvrir les infos de BOOM Control|Abrir información de BOOM Control|App-Info für BOOM Control öffnen|BOOM Control のアプリ情報を開く|打开 BOOM Control 应用信息
If blocked, tap ⋮ → Allow restricted settings, then return to Media access.|En cas de blocage, appuyez sur ⋮ → Autoriser les paramètres restreints, puis revenez à Accès aux médias.|Si está bloqueado, toca ⋮ → Permitir ajustes restringidos y vuelve a Acceso multimedia.|Falls gesperrt, tippe auf ⋮ → Eingeschränkte Einstellungen zulassen und gehe zurück zu Medienzugriff.|ブロックされた場合は ⋮ → 制限付き設定を許可を選び、メディアアクセスに戻ります。|如被限制，请点 ⋮ → 允许受限设置，再返回媒体访问权限。
Media access|Accès aux médias|Acceso multimedia|Medienzugriff|メディアアクセス|媒体访问权限
Granted|Autorisé|Concedido|Erteilt|許可済み|已授权
Not granted|Non autorisé|No concedido|Nicht erteilt|未許可|未授权
Check and download update|Vérifier et télécharger la mise à jour|Buscar y descargar actualización|Update suchen und herunterladen|更新を確認してダウンロード|检查并下载更新
Project links|Liens du projet|Enlaces del proyecto|Projektlinks|プロジェクトのリンク|项目链接
Contribute / Pull request|Contribuer / Pull request|Contribuir / Pull request|Mitwirken / Pull Request|貢献 / プルリクエスト|贡献 / 拉取请求
Share app|Partager l’application|Compartir aplicación|App teilen|アプリを共有|分享应用
Independent Ultimate Ears speaker controller. Not an official Logitech app.|Contrôleur indépendant pour enceintes Ultimate Ears. Application non officielle de Logitech.|Controlador independiente para altavoces Ultimate Ears. No es una aplicación oficial de Logitech.|Unabhängige Ultimate-Ears-Lautsprechersteuerung. Keine offizielle Logitech-App.|Ultimate Ears スピーカー用の独立した操作アプリです。Logitech 公式アプリではありません。|独立的 Ultimate Ears 音箱控制器，非 Logitech 官方应用。
Battery health|État de santé de la batterie|Salud de batería|Akkuzustand|バッテリーの状態|电池健康
Charger status|État du chargeur|Estado del cargador|Ladegerätstatus|充電器の状態|充电器状态
Reading EQ…|Lecture de l’EQ…|Leyendo EQ…|EQ wird gelesen…|EQ を読み取り中…|正在读取均衡器…
Swipe to change EQ · drag points to save Custom|Balayez pour changer d’EQ · faites glisser les points pour enregistrer le profil|Desliza para cambiar EQ · arrastra puntos para guardar perfil|Wischen für EQ-Wechsel · Punkte ziehen zum Speichern|スワイプで EQ 切替・点をドラッグして保存|滑动切换均衡器 · 拖动节点保存自定义
Language confirmed|Langue confirmée|Idioma confirmado|Sprache bestätigt|言語を確認済み|语言已确认
Test battery announcement|Tester l’annonce de batterie|Probar anuncio de batería|Akkuansage testen|バッテリー読み上げを試す|测试电量播报
Choose another language|Choisir une autre langue|Elegir otro idioma|Andere Sprache wählen|別の言語を選択|选择其他语言
Select a speaker first.|Sélectionnez d’abord une enceinte.|Selecciona un altavoz primero.|Zuerst einen Lautsprecher auswählen.|先にスピーカーを選択してください。|请先选择音箱。
Rename|Renommer|Renombrar|Umbenennen|名前を変更|重命名
Check|Vérifier|Comprobar|Prüfen|確認|检查
Confirm changes|Confirmer les modifications|Confirmar cambios|Änderungen bestätigen|変更を確認|确认更改
Date and time|Date et heure|Fecha y hora|Datum und Uhrzeit|日時|日期和时间
Select action|Choisir une action|Elegir acción|Aktion auswählen|操作を選択|选择操作
Speaker volume unavailable.|Volume de l’enceinte indisponible.|Volumen del altavoz no disponible.|Lautsprecherlautstärke nicht verfügbar.|スピーカー音量を取得できません。|无法读取音箱音量。
Speaker not ready.|Enceinte non prête.|Altavoz no listo.|Lautsprecher nicht bereit.|スピーカーの準備ができていません。|音箱尚未就绪。
Bluetooth busy. Try again later.|Bluetooth occupé. Réessayez plus tard.|Bluetooth ocupado. Inténtalo más tarde.|Bluetooth beschäftigt. Später erneut versuchen.|Bluetooth は使用中です。後で再試行してください。|蓝牙忙，请稍后重试。
No speaker selected.|Aucune enceinte sélectionnée.|Ningún altavoz seleccionado.|Kein Lautsprecher ausgewählt.|スピーカーが選択されていません。|未选择音箱。
No paired UE speakers found.|Aucune enceinte UE associée trouvée.|No se encontraron altavoces UE vinculados.|Keine gekoppelten UE-Lautsprecher gefunden.|ペアリング済みの UE スピーカーがありません。|未找到已配对的 UE 音箱。
Read model, color and firmware|Lire le modèle, la couleur et le micrologiciel|Leer modelo, color y firmware|Modell, Farbe und Firmware lesen|モデル・色・ファームウェアを取得|读取型号、颜色和固件
Select a speaker to save custom EQ.|Sélectionnez une enceinte pour enregistrer un EQ personnalisé.|Selecciona un altavoz para guardar un EQ personalizado.|Lautsprecher wählen, um benutzerdefinierten EQ zu speichern.|カスタム EQ を保存するスピーカーを選択してください。|请选择音箱以保存自定义均衡器。
Saved on this device only; speaker writes are not available.|Enregistré sur cet appareil uniquement ; écriture sur l’enceinte indisponible.|Guardado solo en este dispositivo; no se puede escribir en el altavoz.|Nur auf diesem Gerät gespeichert; Schreiben auf den Lautsprecher nicht verfügbar.|このデバイスにのみ保存されます。スピーカーへの書き込みはできません。|仅保存在本设备，无法写入音箱。
No verified iOS transport for speaker voice.|Aucun transport iOS vérifié pour la voix de l’enceinte.|No hay transporte iOS verificado para la voz del altavoz.|Keine verifizierte iOS-Verbindung für die Lautsprecherstimme.|スピーカー音声用の iOS 通信方式は未確認です。|尚无经过验证的 iOS 音箱语音传输方式。
Save name and EQ on iPhone|Enregistrer le nom et l’EQ sur l’iPhone|Guardar nombre y EQ en iPhone|Name und EQ auf dem iPhone speichern|名前と EQ を iPhone に保存|在 iPhone 上保存名称和均衡器""".lineSequence().map{it.split('|')}.filter{it.size==6}.associateBy{it[0]}
    fun text(value:String,code:String):String {
        val index=codes.indexOf(code)+1
        if(index<=0)return value
        if(value.startsWith("✓  "))return "✓  "+text(value.drop(3),code)
        if(value.contains('\n'))return value.split('\n').joinToString("\n"){text(it,code)}
        val aliases=mapOf("Speaker voice language" to "Speaker language","Announce battery" to "Speak battery level","Audio and music" to "Sound and music","Immersive fullscreen" to "Full screen","Haptic feedback" to "Tap haptics","App updates" to "App update","Application language" to "App language","Choose speaker" to "Select speaker","Read battery level" to "Read battery","EQ of speaker" to "Speaker EQ","Rename custom EQ" to "Rename Custom","Read battery information" to "Read battery","Read language" to "Speaker language","Current speaker language" to "Current language")
        val key=aliases[value] ?: value
        rows[key]?.let{return it[index]}
        val colon=value.indexOf(": ")
        if(colon>0){
            val prefix=value.substring(0,colon)
            rows[aliases[prefix] ?: prefix]?.let{return it[index]+value.substring(colon)}
        }
        if(value==value.uppercase(Locale.ROOT))rows.entries.firstOrNull{it.key.uppercase(Locale.ROOT)==value}?.let{return it.value[index].uppercase(Locale.ROOT)}
        return value
    }
}
