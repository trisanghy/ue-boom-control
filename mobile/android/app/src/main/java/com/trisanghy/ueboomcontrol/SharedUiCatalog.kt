package com.trisanghy.ueboomcontrol

/** Shared, offline seven-language UI additions. Source values are not protocol identifiers. */
internal object SharedUiCatalog {
    private val codes=listOf("vi","en","fr","es","de","ja","zh-Hans")
    private val rows="""Bật micro|Enable microphone|Activer le micro|Activar micrófono|Mikrofon einschalten|マイクをオン|开启麦克风
Tắt micro|Disable microphone|Désactiver le micro|Desactivar micrófono|Mikrofon ausschalten|マイクをオフ|关闭麦克风
Bật loa|Turn speaker on|Allumer l’enceinte|Encender altavoz|Lautsprecher einschalten|スピーカーをオン|打开音箱
Tắt loa|Turn speaker off|Éteindre l’enceinte|Apagar altavoz|Lautsprecher ausschalten|スピーカーをオフ|关闭音箱
Đã kết nối âm thanh và điều khiển loa.|Audio and speaker control connected.|Audio et commande connectés.|Audio y control conectados.|Audio und Steuerung verbunden.|音声と操作が接続済み。|音频和控制已连接。
Đã kết nối âm thanh · chưa kết nối điều khiển.|Audio connected · control disconnected.|Audio connecté · commande déconnectée.|Audio conectado · control desconectado.|Audio verbunden · Steuerung getrennt.|音声接続済み・操作未接続。|音频已连接，控制未连接。
Đã nối điều khiển · chưa nối âm thanh Bluetooth.|Control connected · Bluetooth audio disconnected.|Commande connectée · audio Bluetooth déconnecté.|Control conectado · audio Bluetooth desconectado.|Steuerung verbunden · Bluetooth-Audio getrennt.|操作接続済み・Bluetooth音声未接続。|控制已连接，蓝牙音频未连接。
Đã gửi bật · chạm trạng thái để kết nối lại Bluetooth.|Power-on sent · tap status to reconnect Bluetooth.|Allumage envoyé · touchez l’état pour reconnecter Bluetooth.|Encendido enviado · toca el estado para reconectar Bluetooth.|Einschalten gesendet · Status antippen, um Bluetooth neu zu verbinden.|電源オン送信済み・状態をタップして再接続。|已发送开机命令，点击状态重新连接蓝牙。
Bluetooth đang bận. Thử lại sau.|Bluetooth busy. Try again later.|Bluetooth occupé. Réessayez plus tard.|Bluetooth ocupado. Inténtalo más tarde.|Bluetooth beschäftigt. Später erneut versuchen.|Bluetooth は使用中です。後で再試行してください。|蓝牙忙，请稍后重试。
Không mở được cài đặt Bluetooth.|Cannot open Bluetooth settings.|Impossible d’ouvrir les réglages Bluetooth.|No se pueden abrir los ajustes Bluetooth.|Bluetooth-Einstellungen können nicht geöffnet werden.|Bluetooth設定を開けません。|无法打开蓝牙设置。
Chưa kết nối âm thanh. Chọn loa trong Bluetooth.|Audio not connected. Select the speaker in Bluetooth.|Audio non connecté. Sélectionnez l’enceinte dans Bluetooth.|Audio no conectado. Selecciona el altavoz en Bluetooth.|Audio nicht verbunden. Lautsprecher in Bluetooth auswählen.|音声未接続。Bluetoothでスピーカーを選択してください。|音频未连接，请在蓝牙中选择音箱。
Loa có thể đã bật nhưng chưa kết nối với điện thoại này. Không cần xóa ghép đôi.|The speaker may be on but not connected to this phone. No need to unpair.|L’enceinte est peut-être allumée mais non connectée à ce téléphone. Inutile de la dissocier.|El altavoz puede estar encendido pero no conectado a este teléfono. No hace falta desvincularlo.|Der Lautsprecher ist möglicherweise eingeschaltet, aber nicht mit diesem Telefon verbunden. Entkoppeln ist nicht nötig.|スピーカーはオンでもこの端末に未接続の可能性があります。ペアリング解除は不要です。|音箱可能已开机但未连接此手机，无需取消配对。
Đọc lại từ loa, không gửi lệnh bật lần nữa|Read speaker again without resending power-on|Relire l’enceinte sans renvoyer l’allumage|Volver a leer sin reenviar el encendido|Erneut lesen, ohne Einschaltbefehl zu senden|電源オンを再送せず再取得|重新读取音箱，不重复发送开机命令
Chọn đúng loa đã ghép đôi rồi quay lại app|Select the paired speaker, then return to the app|Sélectionnez l’enceinte associée puis revenez à l’application|Selecciona el altavoz vinculado y vuelve a la app|Gekoppelten Lautsprecher auswählen und zur App zurückkehren|ペアリング済みスピーカーを選択してアプリに戻る|选择已配对的音箱后返回应用
Biểu đồ phần trăm pin và điện áp theo thời gian. Chụm để zoom, kéo ngang, chạm đúp đặt lại.|Battery percentage and voltage over time. Pinch to zoom, drag to pan, double-tap to reset.|Pourcentage et tension de la batterie. Pincez pour zoomer, glissez, touchez deux fois pour réinitialiser.|Porcentaje y voltaje de batería. Pellizca para ampliar, arrastra y toca dos veces para restablecer.|Akkustand und Spannung im Zeitverlauf. Zoomen, ziehen, doppelt tippen zum Zurücksetzen.|バッテリー残量と電圧の推移。ピンチで拡大、ドラッグで移動、ダブルタップでリセット。|电量和电压随时间变化。双指缩放，拖动平移，双击重置。
Đọc pin khi mở quản lý pin|Read battery when opening battery management|Lire la batterie à l’ouverture de la gestion|Leer batería al abrir la gestión|Akku beim Öffnen der Akkuverwaltung auslesen|バッテリー管理を開いたときに取得|打开电池管理时读取电量
Đã đầy · đang cắm sạc|Fully charged · plugged in|Charge complète · branché|Carga completa · conectado|Voll geladen · angeschlossen|充電完了・接続中|已充满，充电器已连接
⚡ Đang sạc|⚡ Charging|⚡ En charge|⚡ Cargando|⚡ Wird geladen|⚡ 充電中|⚡ 充电中
Đã đầy|Fully charged|Charge complète|Carga completa|Voll geladen|充電完了|已充满
Chưa có dữ liệu BLE|No BLE data|Aucune donnée BLE|Sin datos BLE|Keine BLE-Daten|BLEデータなし|无 BLE 数据
Đang chờ phản hồi SPP|Waiting for SPP response|En attente de réponse SPP|Esperando respuesta SPP|Warte auf SPP-Antwort|SPP応答待ち|等待 SPP 响应
Còn lại khi rút sạc|Remaining after unplugging|Restant après débranchement|Restante al desconectar|Verbleibend nach Abziehen|充電器を外した後の残量|拔掉充电器后的剩余量
Dòng sạc: —|Charging current: —|Courant de charge : —|Corriente de carga: —|Ladestrom: —|充電電流：—|充电电流：—
Công suất: —|Power: —|Puissance : —|Potencia: —|Leistung: —|電力：—|功率：—
Đã quan sát pin đạt 100%|Battery observed at 100%|Batterie observée à 100 %|Batería observada al 100 %|Akku bei 100 % beobachtet|バッテリー100%を確認|已观察到电量达到 100%
Đang tăng pin|Battery level rising|Niveau de batterie en hausse|Nivel de batería aumentando|Akkustand steigt|バッテリー残量が増加中|电量正在上升
Phiên sạc quan sát được (có thể chưa đầy)|Observed charging session (may not be full)|Session de charge observée (peut être incomplète)|Sesión de carga observada (puede estar incompleta)|Beobachteter Ladevorgang (möglicherweise nicht vollständig)|観測された充電セッション（未完了の場合あり）|观察到的充电过程（可能未充满）
Chọn bản cập nhật|Choose update channel|Choisir le canal de mise à jour|Elegir canal de actualización|Update-Kanal wählen|更新チャネルを選択|选择更新渠道
Ưu tiên bản ổn định. Bạn cũng có thể chọn bản Mobile mới nhất.|Prefer Stable. You can also choose the latest Mobile build.|Privilégiez Stable. Vous pouvez aussi choisir la dernière version Mobile.|Se recomienda Stable. También puedes elegir la última versión Mobile.|Stable bevorzugen. Alternativ die neueste Mobile-Version wählen.|安定版を推奨します。最新Mobile版も選べます。|优先选择稳定版，也可选择最新 Mobile 版。
Kiểm tra Stable (ưu tiên)|Check Stable (recommended)|Vérifier Stable (recommandé)|Buscar Stable (recomendado)|Stable prüfen (empfohlen)|安定版を確認（推奨）|检查稳定版（推荐）
Kiểm tra Mobile mới nhất|Check latest Mobile|Vérifier la dernière version Mobile|Buscar última versión Mobile|Neueste Mobile-Version prüfen|最新Mobile版を確認|检查最新 Mobile 版
Đã hủy cập nhật|Update cancelled|Mise à jour annulée|Actualización cancelada|Update abgebrochen|更新をキャンセル|更新已取消
Nhập tên loa|Enter speaker name|Saisir le nom de l’enceinte|Introduce el nombre del altavoz|Lautsprechername eingeben|スピーカー名を入力|输入音箱名称
Chưa xác minh được thao tác; không tự gửi lại.|Action not verified; no automatic retry.|Action non vérifiée ; pas de nouvel envoi automatique.|Acción no verificada; sin reenvío automático.|Aktion nicht bestätigt; kein automatischer Neuversand.|操作未確認・自動再送しません。|操作未验证，不自动重发。
Đang áp dụng…|Applying…|Application…|Aplicando…|Wird angewendet…|適用中…|正在应用…
Loa đã xác nhận EQ|Speaker confirmed EQ|Égaliseur confirmé par l’enceinte|EQ confirmado por el altavoz|EQ vom Lautsprecher bestätigt|スピーカーがEQを確認|音箱已确认均衡器
Đổi tên Custom|Rename Custom|Renommer le preset personnalisé|Renombrar ajuste personalizado|Custom umbenennen|カスタム名を変更|重命名自定义预设
Vuốt đến một EQ Custom để đổi tên.|Swipe to a Custom EQ to rename it.|Balayez jusqu’à un EQ personnalisé pour le renommer.|Desliza hasta un EQ personalizado para renombrarlo.|Zu einem benutzerdefinierten EQ wischen, um ihn umzubenennen.|カスタムEQまでスワイプして名前を変更。|滑动到自定义均衡器以重命名。
Loa đã xác nhận|Speaker confirmed|Enceinte confirmée|Altavoz confirmado|Vom Lautsprecher bestätigt|スピーカー確認済み|音箱已确认
Đang tải gói ngôn ngữ|Downloading language pack|Téléchargement du pack linguistique|Descargando paquete de idioma|Sprachpaket wird geladen|言語パックをダウンロード中|正在下载语言包
Chưa tải được gói ngôn ngữ|Language pack download failed|Échec du téléchargement du pack linguistique|No se pudo descargar el paquete de idioma|Sprachpaket konnte nicht geladen werden|言語パックを取得できません|语言包下载失败
Kiểm tra mạng rồi chọn lại tiếng Việt.|Check the network and select Vietnamese again.|Vérifiez le réseau puis sélectionnez à nouveau le vietnamien.|Comprueba la red y vuelve a seleccionar vietnamita.|Netzwerk prüfen und Vietnamesisch erneut wählen.|ネットワークを確認してベトナム語を選び直してください。|检查网络后重新选择越南语。
Tự tải gói mới nhất|Automatically download the latest pack|Télécharger automatiquement le dernier pack|Descargar automáticamente el paquete más reciente|Neuestes Paket automatisch laden|最新パックを自動取得|自动下载最新语言包
Tắt Standby|Disable standby|Désactiver la veille|Desactivar espera|Standby deaktivieren|スタンバイを無効化|关闭待机
Bật Standby|Enable standby|Activer la veille|Activar espera|Standby aktivieren|スタンバイを有効化|开启待机
Ghi cài đặt lưu trên loa|Write speaker setting|Enregistrer le réglage sur l’enceinte|Guardar ajuste en el altavoz|Einstellung am Lautsprecher speichern|スピーカー設定を書き込む|写入音箱设置
Phổ tần âm thanh|Audio spectrum|Spectre audio|Espectro de audio|Audiospektrum|音声スペクトラム|音频频谱
Spectrum|Spectrum|Spectre|Espectro|Spektrum|スペクトラム|频谱
Kiểu hiệu ứng spectrum|Spectrum effect|Effet du spectre|Efecto del espectro|Spektrumeffekt|スペクトラム効果|频谱效果
Nguồn Spectrum|Spectrum source|Source du spectre|Fuente del espectro|Spektrumquelle|スペクトラム音源|频谱来源
Chẩn đoán Spectrum|Spectrum diagnostics|Diagnostic du spectre|Diagnóstico del espectro|Spektrumdiagnose|スペクトラム診断|频谱诊断
Micro môi trường|Ambient microphone|Micro ambiant|Micrófono ambiental|Umgebungsmikrofon|周囲音マイク|环境麦克风
Thử micro môi trường|Test ambient microphone|Tester le micro ambiant|Probar micrófono ambiental|Umgebungsmikrofon testen|周囲音マイクをテスト|测试环境麦克风
Thử Visualizer mặc định|Test default visualizer|Tester le visualiseur par défaut|Probar visualizador predeterminado|Standardvisualisierer testen|標準ビジュアライザーをテスト|测试默认可视化器
Cấp quyền micro|Grant microphone permission|Autoriser le micro|Permitir micrófono|Mikrofonberechtigung erteilen|マイクの権限を許可|授予麦克风权限
Tự động · có thể dùng micro khi nghe nhạc|Automatic · may use microphone during playback|Automatique · peut utiliser le micro pendant la lecture|Automático · puede usar el micrófono al reproducir|Automatisch · kann bei Wiedergabe das Mikrofon nutzen|自動・再生中にマイクを使用する場合あり|自动，播放时可能使用麦克风
Đèn theo nhạc|Music-reactive LED|LED réactive à la musique|LED reactivo a la música|Musikreaktive LED|音楽連動LED|音乐律动灯
Mở ứng dụng nguồn đang phát nhạc|Open current music app|Ouvrir l’application de lecture|Abrir aplicación de música actual|Aktuelle Musik-App öffnen|再生中の音楽アプリを開く|打开当前音乐应用
Thông tin ứng dụng|App info|Informations sur l’application|Información de la aplicación|App-Info|アプリ情報|应用信息
Mở quyền thông báo|Open notification access|Ouvrir l’accès aux notifications|Abrir acceso a notificaciones|Benachrichtigungszugriff öffnen|通知アクセスを開く|打开通知访问权限
Cấp quyền đọc bài hát|Grant music access|Autoriser l’accès à la musique|Permitir acceso a la música|Musikzugriff erlauben|音楽情報へのアクセスを許可|授予歌曲读取权限
Chạm để cấp quyền đọc bài hát|Tap to grant music access|Touchez pour autoriser l’accès à la musique|Toca para permitir acceso a la música|Tippen, um Musikzugriff zu erlauben|タップして音楽情報へのアクセスを許可|点击授予歌曲读取权限
Đã cấp quyền|Permission granted|Autorisation accordée|Permiso concedido|Berechtigung erteilt|権限許可済み|已授予权限
Chưa cấp quyền|Permission not granted|Autorisation non accordée|Permiso no concedido|Berechtigung nicht erteilt|権限未許可|未授予权限
Mở cài đặt|Open settings|Ouvrir les réglages|Abrir ajustes|Einstellungen öffnen|設定を開く|打开设置
Mở Bluetooth hệ thống|Open system Bluetooth|Ouvrir Bluetooth système|Abrir Bluetooth del sistema|System-Bluetooth öffnen|システムBluetoothを開く|打开系统蓝牙
Tua bài hát|Seek track|Parcourir la piste|Buscar posición en la pista|Titelposition ändern|再生位置を変更|调整播放进度
Bài trước|Previous track|Piste précédente|Pista anterior|Vorheriger Titel|前の曲|上一首
Bài tiếp|Next track|Piste suivante|Pista siguiente|Nächster Titel|次の曲|下一首
Phát hoặc dừng|Play or pause|Lire ou mettre en pause|Reproducir o pausar|Wiedergabe oder Pause|再生・一時停止|播放或暂停
Tắt hoặc bật tiếng|Mute or unmute|Couper ou rétablir le son|Silenciar o activar sonido|Stumm oder Ton an|ミュート切替|静音或取消静音
Âm lượng loa, 0 đến 31|Speaker volume, 0 to 31|Volume de l’enceinte, 0 à 31|Volumen del altavoz, 0 a 31|Lautsprecherlautstärke, 0 bis 31|スピーカー音量、0〜31|音箱音量，0 至 31
Tăng âm lượng trên loa|Increase speaker volume|Augmenter le volume de l’enceinte|Subir volumen del altavoz|Lautsprecherlautstärke erhöhen|スピーカー音量を上げる|提高音箱音量
Giảm âm lượng trên loa|Decrease speaker volume|Diminuer le volume de l’enceinte|Bajar volumen del altavoz|Lautsprecherlautstärke senken|スピーカー音量を下げる|降低音箱音量
Loa: chạm để bật, giữ 1 giây để tắt|Speaker: tap to turn on, hold 1 second to turn off|Enceinte : toucher pour allumer, maintenir 1 seconde pour éteindre|Altavoz: toca para encender, mantén 1 segundo para apagar|Lautsprecher: antippen zum Einschalten, 1 Sekunde halten zum Ausschalten|タップでオン、1秒長押しでオフ|音箱：点击开机，长按 1 秒关机
Đang tắt loa, chờ ngắt kết nối|Turning off speaker, waiting for disconnection|Extinction, attente de déconnexion|Apagando altavoz, esperando desconexión|Lautsprecher wird ausgeschaltet, warte auf Trennung|電源オフ中・切断待ち|正在关闭音箱，等待断开
Đang bật loa, chờ xác nhận kết nối|Turning on speaker, waiting for connection|Allumage, attente de connexion|Encendiendo altavoz, esperando conexión|Lautsprecher wird eingeschaltet, warte auf Verbindung|電源オン中・接続待ち|正在开启音箱，等待确认连接
Cần quyền Bluetooth|Bluetooth permission required|Autorisation Bluetooth requise|Se requiere permiso Bluetooth|Bluetooth-Berechtigung erforderlich|Bluetooth権限が必要|需要蓝牙权限
Âm lượng tối đa|Maximum volume|Volume maximal|Volumen máximo|Maximale Lautstärke|最大音量|最大音量
Âm lượng tối thiểu|Minimum volume|Volume minimal|Volumen mínimo|Minimale Lautstärke|最小音量|最小音量
Giữ nguyên tỷ lệ ảnh, tự lưu lựa chọn.|Keep image proportions and save the selection automatically.|Conserver les proportions et enregistrer le choix automatiquement.|Mantener proporciones y guardar la selección automáticamente.|Bildproportionen beibehalten und Auswahl automatisch speichern.|画像の比率を保ち、選択を自動保存。|保持图片比例并自动保存选择。
Mã nguồn dự án|Project source code|Code source du projet|Código fuente del proyecto|Projektquellcode|プロジェクトのソースコード|项目源代码
Kiểm tra kết nối loa|Check speaker connection|Vérifier la connexion de l’enceinte|Comprobar conexión del altavoz|Lautsprecherverbindung prüfen|スピーカー接続を確認|检查音箱连接
Sao chép log đầy đủ|Copy full log|Copier le journal complet|Copiar registro completo|Vollständiges Protokoll kopieren|ログ全体をコピー|复制完整日志
Đã sao chép log đầy đủ.|Full log copied.|Journal complet copié.|Registro completo copiado.|Vollständiges Protokoll kopiert.|ログ全体をコピーしました。|已复制完整日志。
Thử kiểm tra lại|Check again|Vérifier à nouveau|Volver a comprobar|Erneut prüfen|再確認|重新检查
Hoàn tất|Completed|Terminé|Completado|Abgeschlossen|完了|已完成
Đã xác nhận|Confirmed|Confirmé|Confirmado|Bestätigt|確認済み|已确认
Mã truy cập GitHub|GitHub access token|Jeton d’accès GitHub|Token de acceso de GitHub|GitHub-Zugriffstoken|GitHubアクセストークン|GitHub 访问令牌
Dừng chế độ test|Stop test mode|Arrêter le mode test|Detener modo de prueba|Testmodus stoppen|テストモードを停止|停止测试模式
Bật chế độ test|Start test mode|Démarrer le mode test|Iniciar modo de prueba|Testmodus starten|テストモードを開始|启动测试模式
Nhập mã GitHub|Enter GitHub token|Saisir le jeton GitHub|Introduce token de GitHub|GitHub-Token eingeben|GitHubトークンを入力|输入 GitHub 令牌
Đổi mã GitHub|Change GitHub token|Modifier le jeton GitHub|Cambiar token de GitHub|GitHub-Token ändern|GitHubトークンを変更|更换 GitHub 令牌
Dừng stress test nút|Stop button stress test|Arrêter le test intensif des boutons|Detener prueba de estrés de botones|Tasten-Stresstest stoppen|ボタン負荷テストを停止|停止按键压力测试
Chạy stress test nút|Run button stress test|Lancer le test intensif des boutons|Ejecutar prueba de estrés de botones|Tasten-Stresstest starten|ボタン負荷テストを実行|运行按键压力测试
Dừng kiểm tra pin nâng cao|Stop advanced battery test|Arrêter le test avancé de batterie|Detener prueba avanzada de batería|Erweiterten Akkutest stoppen|詳細バッテリーテストを停止|停止高级电池测试
Chạy kiểm tra pin nâng cao|Run advanced battery test|Lancer le test avancé de batterie|Ejecutar prueba avanzada de batería|Erweiterten Akkutest starten|詳細バッテリーテストを実行|运行高级电池测试
Đã cắm|Plugged in|Branché|Conectado|Angeschlossen|接続済み|已接入
Đã rút|Unplugged|Débranché|Desconectado|Abgezogen|取り外し済み|已拔出
Chưa đánh dấu|Not marked|Non marqué|Sin marcar|Nicht markiert|未マーク|未标记
Chưa lưu|Not saved|Non enregistré|No guardado|Nicht gespeichert|未保存|未保存
Đã lưu|Saved|Enregistré|Guardado|Gespeichert|保存済み|已保存
Đọc lại|Read again|Relire|Volver a leer|Erneut lesen|再取得|重新读取
Lưu thay đổi|Save changes|Enregistrer les modifications|Guardar cambios|Änderungen speichern|変更を保存|保存更改
Thêm lịch|Add schedule|Ajouter une programmation|Añadir programación|Zeitplan hinzufügen|スケジュールを追加|添加计划
Sửa lịch|Edit schedule|Modifier la programmation|Editar programación|Zeitplan bearbeiten|スケジュールを編集|编辑计划
Xóa lịch|Delete schedule|Supprimer la programmation|Eliminar programación|Zeitplan löschen|スケジュールを削除|删除计划
Hủy sửa|Cancel editing|Annuler la modification|Cancelar edición|Bearbeitung abbrechen|編集をキャンセル|取消编辑
Một lần|Once|Une fois|Una vez|Einmal|1回|一次
Hằng ngày|Daily|Quotidien|Diario|Täglich|毎日|每天
Chủ nhật|Sunday|Dimanche|Domingo|Sonntag|日曜日|星期日
Thời gian|Time|Heure|Hora|Zeit|時刻|时间
Lặp|Repeat|Répéter|Repetir|Wiederholen|繰り返し|重复
Hẹn nhanh|Quick timer|Minuteur rapide|Temporizador rápido|Schnelltimer|クイックタイマー|快捷定时
Chọn thời lượng|Choose duration|Choisir la durée|Elegir duración|Dauer wählen|時間を選択|选择时长
Đầu ra hiện tại của Mac|Current Mac output|Sortie actuelle du Mac|Salida actual del Mac|Aktuelle Mac-Ausgabe|Macの現在の出力|Mac 当前输出
Khởi động cùng hệ thống|Launch at login|Lancer à l’ouverture de session|Iniciar al iniciar sesión|Bei Anmeldung starten|ログイン時に起動|登录时启动
Ẩn khi khởi động|Hide on launch|Masquer au lancement|Ocultar al iniciar|Beim Start ausblenden|起動時に非表示|启动时隐藏
Cho phép trong Login Items|Allow in Login Items|Autoriser dans les éléments d’ouverture|Permitir en ítems de inicio|In Anmeldeobjekten erlauben|ログイン項目で許可|在登录项中允许
Chưa có ảnh|No image|Aucune image|Sin imagen|Kein Bild|画像なし|无图片
Lỗi tải ảnh lớn|Large image download failed|Échec du téléchargement de l’image|Error al descargar imagen grande|Großes Bild konnte nicht geladen werden|大きな画像を取得できません|大图下载失败
Ảnh đã duyệt|Approved image|Image approuvée|Imagen aprobada|Freigegebenes Bild|承認済み画像|已审核图片
Lưu tên|Save name|Enregistrer le nom|Guardar nombre|Namen speichern|名前を保存|保存名称
Lưu Custom|Save Custom|Enregistrer le preset personnalisé|Guardar ajuste personalizado|Custom speichern|カスタムを保存|保存自定义预设
Áp dụng|Apply|Appliquer|Aplicar|Anwenden|適用|应用
Cài đặt nâng cao|Advanced settings|Réglages avancés|Ajustes avanzados|Erweiterte Einstellungen|詳細設定|高级设置
Cài đặt hệ thống|System Settings|Réglages système|Ajustes del sistema|Systemeinstellungen|システム設定|系统设置
Trang chủ|Home|Accueil|Inicio|Startseite|ホーム|主页
Chờ kết nối|Waiting for connection|En attente de connexion|Esperando conexión|Warte auf Verbindung|接続待ち|等待连接
Đang tắt…|Turning off…|Extinction…|Apagando…|Wird ausgeschaltet…|オフにしています…|正在关闭…
Đang bật…|Turning on…|Allumage…|Encendiendo…|Wird eingeschaltet…|オンにしています…|正在开启…
Đang khởi tạo Bluetooth…|Initializing Bluetooth…|Initialisation Bluetooth…|Inicializando Bluetooth…|Bluetooth wird initialisiert…|Bluetooth初期化中…|正在初始化蓝牙…
Dữ liệu minh họa CI · không kết nối Bluetooth|CI sample data · no Bluetooth connection|Données de démonstration CI · sans Bluetooth|Datos de muestra CI · sin Bluetooth|CI-Beispieldaten · keine Bluetooth-Verbindung|CIサンプルデータ・Bluetooth未接続|CI 示例数据，未连接蓝牙
Đang nháy|Pulsing|Clignotement|Pulsando|Pulsiert|点滅中|闪烁中
Đã bật · chờ nhạc|On · waiting for audio|Activé · attente audio|Activado · esperando audio|Aktiv · warte auf Audio|オン・音声待ち|已开启，等待音频
Đã bật · chờ nhịp|On · waiting for beat|Activé · attente du rythme|Activado · esperando ritmo|Aktiv · warte auf Takt|オン・ビート待ち|已开启，等待节拍
Chờ hết nhịp…|Finishing pulse…|Fin de l’impulsion…|Finalizando pulso…|Impuls wird beendet…|点滅終了待ち…|等待闪烁结束…
Cột bo tròn|Rounded bars|Barres arrondies|Barras redondeadas|Abgerundete Balken|丸いバー|圆角柱
Tự động|Automatic|Automatique|Automático|Automatisch|自動|自动
Bật|On|Activé|Activado|Ein|オン|开启
Tắt|Off|Désactivé|Desactivado|Aus|オフ|关闭
Đang phát|Playing|En lecture|Reproduciendo|Wiedergabe läuft|再生中|正在播放
Chưa phát|Not playing|Pas de lecture|Sin reproducción|Keine Wiedergabe|未再生|未播放
Có tín hiệu|Signal present|Signal présent|Hay señal|Signal vorhanden|信号あり|有信号
Chưa có mẫu mới|No recent samples|Aucun échantillon récent|Sin muestras recientes|Keine aktuellen Samples|新しいサンプルなし|无新样本
Kiểm tra quyền và tín hiệu thật|Check permissions and real signal|Vérifier les autorisations et le signal réel|Comprobar permisos y señal real|Berechtigungen und echtes Signal prüfen|権限と実信号を確認|检查权限及真实信号
Cột đối xứng|Symmetric bars|Barres symétriques|Barras simétricas|Symmetrische Balken|対称バー|对称柱
LED phân đoạn|Segmented LED|LED segmentées|LED segmentados|Segmentierte LEDs|分割LED|分段 LED
Chấm nhảy|Bouncing dots|Points rebondissants|Puntos saltarines|Springende Punkte|跳ねるドット|跳动圆点
Cột giữ đỉnh|Peak-hold bars|Barres à crête mémorisée|Barras con retención de pico|Balken mit Spitzenwert|ピーク保持バー|峰值保持柱
Sóng cong|Curved wave|Onde incurvée|Onda curva|Kurvenwelle|曲線波|曲线波
Sóng phủ màu|Filled wave|Onde remplie|Onda rellena|Gefüllte Welle|塗りつぶし波|填充波
Sóng đôi|Double wave|Double onde|Onda doble|Doppelwelle|二重波|双波
Cột đầu chấm|Dot-topped bars|Barres à points|Barras con puntos|Balken mit Punkten|ドット付きバー|圆点顶柱
Vạch viên nang|Capsule bars|Barres capsules|Barras cápsula|Kapselbalken|カプセルバー|胶囊条
Chấm kép|Double dots|Points doubles|Puntos dobles|Doppelpunkte|二重ドット|双圆点
Kim phổ|Spectrum needles|Aiguilles spectrales|Agujas espectrales|Spektrumnadeln|スペクトル針|频谱指针
Cột xen kẽ|Alternating bars|Barres alternées|Barras alternas|Wechselnde Balken|交互バー|交替柱
Bậc thang|Staircase|Escalier|Escalera|Treppenstufen|階段|阶梯
Sóng nhiều lớp|Layered waves|Ondes superposées|Ondas superpuestas|Mehrschichtige Wellen|多層波|多层波
Dải ngang|Horizontal bands|Bandes horizontales|Bandas horizontales|Horizontale Bänder|水平バンド|水平条带
Cột cầu vồng RGB|RGB rainbow bars|Barres arc-en-ciel RGB|Barras arcoíris RGB|RGB-Regenbogenbalken|RGBレインボーバー|RGB 彩虹柱
Cột neon đối xứng|Symmetric neon bars|Barres néon symétriques|Barras neón simétricas|Symmetrische Neonbalken|対称ネオンバー|对称霓虹柱
Chấm cầu vồng|Rainbow dots|Points arc-en-ciel|Puntos arcoíris|Regenbogenpunkte|レインボードット|彩虹圆点
Sóng tím hồng neon|Pink-purple neon wave|Onde néon rose-violet|Onda neón rosa-violeta|Rosa-violette Neonwelle|ピンク紫ネオン波|粉紫霓虹波
Sóng cực quang|Aurora wave|Onde aurore|Onda aurora|Polarlichtwelle|オーロラ波|极光波
Sóng hoàng hôn|Sunset wave|Onde coucher de soleil|Onda atardecer|Sonnenuntergangswelle|夕焼け波|日落波
Đang chọn: |Selected: |Sélection : |Selección: |Ausgewählt: |選択中：|已选择：
Mức âm lượng hẹn giờ|Scheduled volume level|Volume programmé|Volumen programado|Geplante Lautstärke|予約音量|定时音量
Chọn thời điểm trong tương lai.|Choose a future time.|Choisissez une heure future.|Elige una hora futura.|Wählen Sie einen zukünftigen Zeitpunkt.|未来の時刻を選択してください。|请选择未来时间。
Loa chưa bật · Custom đã lưu trong app|Speaker off · Custom saved in app|Enceinte éteinte · preset enregistré dans l’application|Altavoz apagado · ajuste guardado en la app|Lautsprecher aus · Custom in der App gespeichert|スピーカーオフ・カスタムはアプリに保存済み|音箱未开机，自定义预设已保存到应用
Bluetooth bận · vuốt hoặc kéo lại để áp dụng|Bluetooth busy · swipe or drag again to apply|Bluetooth occupé · balayez ou glissez à nouveau|Bluetooth ocupado · desliza o arrastra de nuevo|Bluetooth beschäftigt · erneut wischen oder ziehen|Bluetooth使用中・再度スワイプまたはドラッグ|蓝牙忙，请再次滑动或拖动应用
Biểu đồ phần trăm pin và điện áp theo thời gian. Chụm hai ngón để thu phóng, kéo ngang để xem, chạm đúp để đặt lại.|Battery percentage and voltage over time. Pinch to zoom, drag to pan, double-tap to reset.|Pourcentage et tension de la batterie. Pincez pour zoomer, glissez, touchez deux fois pour réinitialiser.|Porcentaje y voltaje de batería. Pellizca para ampliar, arrastra y toca dos veces para restablecer.|Akkustand und Spannung im Zeitverlauf. Zoomen, ziehen, doppelt tippen zum Zurücksetzen.|バッテリー残量と電圧の推移。ピンチで拡大、ドラッグで移動、ダブルタップでリセット。|电量和电压随时间变化。双指缩放，拖动平移，双击重置。
Để hiện tên bài hát, ảnh bìa và điều khiển nhạc, cần cho phép {app} truy cập thông báo.|To display track names, artwork and music controls, allow {app} to access notifications.|Pour afficher les titres, les pochettes et les commandes, autorisez {app} à accéder aux notifications.|Para mostrar títulos, carátulas y controles, permite a {app} acceder a las notificaciones.|Für Titel, Cover und Musiksteuerung muss {app} auf Benachrichtigungen zugreifen dürfen.|曲名・ジャケット・音楽操作を表示するには、{app}の通知アクセスを許可してください。|要显示歌曲名称、封面及控制，请允许 {app} 访问通知。
Nếu Android báo cài đặt bị hạn chế: chọn Thông tin ứng dụng, bấm ⋮ góc trên, chọn Cho phép cài đặt bị hạn chế (nếu có), xác nhận rồi quay lại. Nếu không bị chặn, bỏ qua bước này.|If Android restricts access, open App info, tap ⋮, select Allow restricted settings if available, confirm and return. Skip this step if unrestricted.|Si Android restreint l’accès, ouvrez les informations de l’application, touchez ⋮, autorisez les paramètres restreints si possible, confirmez et revenez. Sinon, ignorez cette étape.|Si Android restringe el acceso, abre Información de la aplicación, pulsa ⋮, permite los ajustes restringidos si aparecen, confirma y vuelve. Si no hay restricción, omite este paso.|Bei eingeschränktem Zugriff App-Info öffnen, ⋮ antippen, eingeschränkte Einstellungen zulassen (falls vorhanden), bestätigen und zurückkehren. Ohne Einschränkung überspringen.|Androidで制限されている場合はアプリ情報の⋮から制限付き設定を許可し、確認して戻ります。制限がなければスキップしてください。|若 Android 限制访问，请打开应用信息，点击 ⋮，如有选项则允许受限设置，确认后返回。未受限可跳过。
Chọn Mở quyền thông báo, bật quyền truy cập thông báo cho {app} và xác nhận Cho phép.|Open notification access, enable access for {app}, and confirm Allow.|Ouvrez l’accès aux notifications, activez-le pour {app} et confirmez Autoriser.|Abre el acceso a notificaciones, actívalo para {app} y confirma Permitir.|Benachrichtigungszugriff öffnen, für {app} aktivieren und bestätigen.|通知アクセスを開き、{app}を許可して確認します。|打开通知访问权限，为 {app} 启用权限并确认允许。
Quay lại ứng dụng. Khi quyền được cấp, khung nhạc tự cập nhật và thao tác bình thường.|Return to the app. The music panel updates automatically once permission is granted.|Revenez à l’application. Le panneau musical se met à jour automatiquement après autorisation.|Vuelve a la app. El panel musical se actualiza automáticamente al conceder el permiso.|Zur App zurückkehren. Nach Freigabe aktualisiert sich das Musikfeld automatisch.|アプリに戻ると、許可後に音楽パネルが自動更新されます。|返回应用，授权后音乐面板将自动更新。
Chọn Mở quyền thông báo.|Open notification access.|Ouvrez l’accès aux notifications.|Abre el acceso a notificaciones.|Benachrichtigungszugriff öffnen.|通知アクセスを開きます。|打开通知访问权限。
Chọn {app}, bật quyền truy cập thông báo và xác nhận Cho phép.|Select {app}, enable notification access, and confirm Allow.|Sélectionnez {app}, activez l’accès et confirmez Autoriser.|Selecciona {app}, activa el acceso y confirma Permitir.|{app} wählen, Zugriff aktivieren und bestätigen.|{app}を選択し、通知アクセスを許可して確認します。|选择 {app}，开启通知访问权限并确认允许。
Quay lại ứng dụng. Nếu cần kiểm tra cài đặt, chọn Thông tin ứng dụng.|Return to the app. Open App info if you need to check settings.|Revenez à l’application. Ouvrez les informations de l’application si nécessaire.|Vuelve a la app. Abre Información de la aplicación si necesitas revisar ajustes.|Zur App zurückkehren. Bei Bedarf App-Info öffnen.|アプリに戻ります。必要ならアプリ情報を開いて設定を確認してください。|返回应用，如需检查设置请打开应用信息。
Xác nhận đầu ra âm thanh|Confirm audio output|Confirmer la sortie audio|Confirmar salida de audio|Audioausgabe bestätigen|音声出力を確認|确认音频输出
Dùng đầu ra âm thanh này|Use this audio output|Utiliser cette sortie audio|Usar esta salida de audio|Diese Audioausgabe verwenden|この音声出力を使用|使用此音频输出
Chọn loa để lưu EQ Custom.|Select a speaker to save custom EQ.|Sélectionnez une enceinte pour enregistrer l’EQ personnalisé.|Selecciona un altavoz para guardar el EQ personalizado.|Lautsprecher zum Speichern des Custom-EQ wählen.|カスタムEQを保存するスピーカーを選択。|选择音箱以保存自定义均衡器。
Chỉ lưu trong ứng dụng; chưa thể áp dụng lên loa.|Saved in the app only; cannot apply to the speaker yet.|Enregistré dans l’application uniquement ; pas encore applicable à l’enceinte.|Guardado solo en la app; aún no se puede aplicar al altavoz.|Nur in der App gespeichert; noch nicht am Lautsprecher anwendbar.|アプリ内のみ保存・スピーカーへの適用は未対応。|仅保存在应用中，暂无法应用到音箱。
Giọng loa mặc định|Default speaker voice|Voix par défaut de l’enceinte|Voz predeterminada del altavoz|Standardstimme des Lautsprechers|スピーカーの標準音声|默认音箱语音
Tiếng Việt · tải gói mới nhất|Vietnamese · download latest pack|Vietnamien · télécharger le dernier pack|Vietnamita · descargar último paquete|Vietnamesisch · neuestes Paket laden|ベトナム語・最新パックを取得|越南语，下载最新语音包
Tiếng Việt phát qua ứng dụng. iOS chưa hỗ trợ đổi giọng tích hợp trong loa.|Vietnamese voice plays through the app. iOS does not yet support changing built-in speaker voice.|La voix vietnamienne est lue par l’application. iOS ne permet pas encore de changer la voix intégrée.|La voz vietnamita se reproduce desde la app. iOS aún no permite cambiar la voz integrada.|Vietnamesische Stimme über die App. iOS unterstützt noch keinen Wechsel der eingebauten Lautsprecherstimme.|ベトナム語音声はアプリから再生します。iOSは内蔵音声の変更に未対応です。|越南语语音通过应用播放。iOS 暂不支持更改音箱内置语音。
Mở Cài đặt > Bluetooth, chọn loa và kết nối. Sau đó quay lại BOOM Control và chọn loa. Có thể dùng nút chọn đầu ra âm thanh cạnh nút nguồn nếu đã ghép đôi.|Open Settings > Bluetooth, select and connect your speaker. Return to BOOM Control and select it. If paired, use the audio output button next to power.|Ouvrez Réglages > Bluetooth, sélectionnez et connectez l’enceinte. Revenez à BOOM Control et sélectionnez-la. Si elle est associée, utilisez le bouton de sortie audio près de l’alimentation.|Abre Ajustes > Bluetooth, selecciona y conecta el altavoz. Vuelve a BOOM Control y selecciónalo. Si está vinculado, usa el botón de salida junto al de encendido.|Einstellungen > Bluetooth öffnen, Lautsprecher auswählen und verbinden. Zu BOOM Control zurückkehren und auswählen. Bei Kopplung die Audioausgabe neben der Ein/Aus-Taste nutzen.|設定 > Bluetoothでスピーカーを接続し、BOOM Controlに戻って選択します。ペアリング済みなら電源横の音声出力ボタンを使えます。|打开设置 > 蓝牙，选择并连接音箱，返回 BOOM Control 后选择音箱。已配对时可使用电源旁的音频输出按钮。
Đang nghe nhạc · LED thật|Listening to music · physical LED|Écoute de musique · LED réelle|Escuchando música · LED físico|Musik wird erkannt · echte LED|音楽検出中・実LED|正在监听音乐，实体 LED
Chờ nhạc · chỉ xem trước trên màn hình|Waiting for music · screen preview only|Attente de musique · aperçu à l’écran|Esperando música · solo vista previa|Warte auf Musik · nur Bildschirmvorschau|音楽待ち・画面プレビューのみ|等待音乐，仅屏幕预览
Chờ hết nhịp rồi tắt…|Finishing pulse before stopping…|Fin de l’impulsion avant arrêt…|Terminando pulso antes de detener…|Impuls vor dem Ausschalten beenden…|点滅終了後に停止…|闪烁结束后停止…
Tắt chế độ micro trước khi test LED.|Turn off microphone mode before LED testing.|Désactivez le mode micro avant le test LED.|Desactiva el modo micrófono antes de probar LED.|Mikrofonmodus vor dem LED-Test ausschalten.|LEDテスト前にマイクモードをオフにしてください。|测试 LED 前请关闭麦克风模式。
Cấp quyền âm thanh rồi bấm bật nháy theo nhạc.|Grant audio permission, then enable music-reactive LED.|Autorisez l’audio puis activez les LED réactives à la musique.|Permite el audio y activa LED reactivo a la música.|Audioberechtigung erteilen und musikreaktive LED aktivieren.|音声権限を許可して音楽連動LEDをオンにします。|授予音频权限后开启音乐律动灯。
Chưa bật được chế độ chạy nền.|Could not start background mode.|Impossible de démarrer le mode arrière-plan.|No se pudo iniciar el modo en segundo plano.|Hintergrundmodus konnte nicht gestartet werden.|バックグラウンドモードを開始できません。|无法启动后台模式。
Bắt đầu test 5 kiểu · quan sát trực tiếp đèn loa.|Starting five-mode test · watch the physical speaker LED.|Test de cinq modes · observez la LED de l’enceinte.|Iniciando prueba de cinco modos · observa el LED del altavoz.|Fünf-Modi-Test startet · Lautsprecher-LED beobachten.|5モードテスト開始・実LEDを確認。|开始五种模式测试，请观察音箱实体灯。
Đã bật · chờ dữ liệu âm thanh. Không cần nhận diện ứng dụng phát nhạc.|Enabled · waiting for audio data. Music app detection is not required.|Activé · attente de données audio. Pas besoin d’identifier le lecteur.|Activado · esperando datos de audio. No es necesario detectar la app de música.|Aktiviert · warte auf Audiodaten. Musik-App muss nicht erkannt werden.|オン・音声データ待ち。音楽アプリの検出は不要です。|已开启，等待音频数据，无需识别音乐应用。""".lineSequence().map{it.split('|')}.filter{it.size==7}.toList()
    private val source=rows.associateBy{it[0]}
    private val english=rows.associateBy{it[1]}
    fun text(value:String,code:String):String? {
        val index=codes.indexOf(code)
        if(index<0)return null
        return (source[value] ?: english[value])?.get(index)
    }
}
