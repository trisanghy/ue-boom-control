import Foundation

// Offline UI catalog; speaker firmware voice languages remain independent.
enum ExtraUILanguage {
    static let choices: [(String,String)] = [("en","English"),("vi","Tiếng Việt"),("fr","Français"),("es","Español"),("de","Deutsch"),("ja","日本語"),("zh-Hans","简体中文")]
    static func normalize(_ code: String?) -> String { choices.contains(where: { $0.0 == code }) ? (code ?? "en") : "en" }
    static func name(_ code: String) -> String { choices.first(where: { $0.0 == code })?.1 ?? "English" }
    private static let rows: [String:[String]] = {
        let source = """
Settings|Paramètres|Ajustes|Einstellungen|設定|设置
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
"""
        return Dictionary(uniqueKeysWithValues: source.split(separator:"\n").map { $0.components(separatedBy:"|") }.filter { $0.count == 6 }.map { ($0[0],$0) })
    }()
    static func text(_ value: String, _ code: String) -> String {
        guard let index = choices.dropFirst(2).firstIndex(where: { $0.0 == code }) else { return value }
        let column = index - 1
        if value.hasPrefix("✓  ") { return "✓  " + text(String(value.dropFirst(3)),code) }
        if value.contains("\n") { return value.components(separatedBy:"\n").map { text($0,code) }.joined(separator:"\n") }
        if let row = rows[value] { return row[column] }
        if value == value.uppercased(), let row = rows.first(where: { $0.key.uppercased() == value })?.value { return row[column].uppercased() }
        return value
    }
}
