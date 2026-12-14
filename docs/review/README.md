# XPlayer2 для Android. Ревью 1.1.2b3 (37)

Исходное состояние [main на b830403](https://github.com/Xandir150/Xplayer2/tree/b8304036d081360c2cfc9632e996057adcd38fa0), 14 декабря 2026 года. Ссылки закреплены за этой версией. Ниже описано поведение до исправлений.

Статическое ревью Kotlin, XML, манифеста, сборки, тестов и истории проекта. Сценарии выведены из кода и расчётов, воспроизведение на устройствах ещё предстоит. Для minSdk 29 (Android 10), targetSdk 36 предусмотрены ARMv7 и ARM64. Сборка Play не включает VITURE SDK. Проверены 106 XML-ресурсов, в том числе 27 макетов. В исходной версии найдено 667 аннотаций @Test в test и 11 в androidTest. В обоих libffmpegJNI.so сегменты LOAD выровнены на 16 КБ. Это не гарантирует совместимость всего APK.

P1 (01–05) — проверить до стабильного релиза. P2 (06–17) — следующая очередь. P3 (18) — удобство первого запуска. Нагрузку проверять на регрессии, без изменения алгоритмов декодирования и обработки глубины.

Связанные материалы — [исправленное зависание Pocket TV](https://github.com/Xandir150/Xplayer2/issues/9), [Android 17 и XREAL](https://github.com/Xandir150/Xplayer2/issues/17), [предыдущая работа со сгибом](https://github.com/Xandir150/Xplayer2/commit/9a30a0142c7673f053cbf7422d5a52644f5cb485).

## 01 · P1 · Плеер может принять OU за SBS до первого кадра

_Модель порядка событий_

На экране 32:9 при размере видео 0 × 0 функция guess возвращает Mono. Плеер выбирает SBS и запоминает его как ручной выбор. Если сведения о формате OU приходят позже, флаг уже запрещает пересчёт. Ошибочный режим может сохраниться в истории.

**Предложение** — Ввести состояние «формат ещё неизвестен». Хранить отдельно выбор пользователя и результат автоопределения. Явные метаданные учитывать до эвристики экрана.

**Проверка** — Новый OU-файл без истории открыть при уже включённом 32:9. Повторить с обратным порядком событий. В обоих случаях получить OU, сохранив ручной SBS.

[SourceLayoutRule.kt L35](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/SourceLayoutRule.kt#L35) · [PlayerActivity.kt L1190](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1190) · [PlayerActivity.kt L1236](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1236) · [PlayerActivity.kt L2130](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2130) · [PlayerActivity.kt L2457](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2457) · [PlayerActivity.kt L2357](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2357)

## 02 · P1 · Без модели кнопка может зациклиться на 2D

_Модель переходов при ошибке загрузки_

Если у стереофайла 16:9 нет метаданных, он может определиться как Mono. Из 2D кнопка сначала включает Lazy 3D. При ошибке загрузки или запуска модели плеер возвращается в 2D. Следующее нажатие повторяет ту же попытку. До OU и SBS пользователь не доходит.

**Предложение** — Вынести «Авто», «2D», «SBS», «OU» и «2D в 3D» в меню с прямым выбором. Оставить последнюю функцию доступной на слабых устройствах, если пользователь её выбрал.

**Проверка** — Без сети и без модели открыть 16:9 с двумя ракурсами. Выбрать SBS с пульта и касанием. Повторить после ошибки инициализации модели.

[PlayerActivity.kt L2689](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2689) · [PlayerActivity.kt L2725](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2725) · [PlayerActivity.kt L2777](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2777) · [PlayerActivity.kt L3085](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3085) · [PlayerActivity.kt L3157](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3157) · [RemoteControlActivity.kt L746](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/RemoteControlActivity.kt#L746)

## 03 · P1 · Преобразование 2D в 3D переходит на следующий файл

_Путь смены источника в одной Activity_

При новом Intent освобождается плеер, но активная обработка глубины и её загрузка остаются. При наличии карты глубины GL отдаёт ей приоритет перед настоящей стереопарой. При переходе в PC Link отключение уже есть.

**Предложение** — Перед заменой фильма выключать Lazy 3D, отменять загрузку и привязывать асинхронные результаты к текущему источнику. Повторно использовать готовый код остановки.

**Проверка** — Запустить 2D в 3D, затем передать в тот же экземпляр плеера SBS и OU. Повторить во время загрузки. Новый фильм должен использовать исходные ракурсы.

[PlayerActivity.kt L735](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L735) · [PlayerActivity.kt L2424](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2424) · [PlayerActivity.kt L3119](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3119) · [PlayerActivity.kt L3282](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3282) · [PlayerActivity.kt L3505](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3505) · [OuToSbsGlView.kt L730](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/OuToSbsGlView.kt#L730)

## 04 · P1 · Не все экраны дублируются для обоих глаз

_Разметка и диалоги на основном дисплее 32:9_

Главная и плеер используют SbsMirrorLayout. Экран подключения ПК и общий браузер VK, Яндекс Диска и Облака Mail используют обычный LinearLayout. Код сопряжения выводится в стандартном AlertDialog. На разделённом экране части интерфейса могут попасть в разные глаза.

**Предложение** — Применить общий контейнер для этих экранов и адаптировать диалоги сопряжения. Сохранить обычную разметку 16:9. Предусмотреть ручное включение вывода для обоих глаз.

**Проверка** — В 32:9 закрывать поочерёдно каждый глаз. В каждом должны целиком читаться код, кнопки подтверждения, поле поиска и вся строка файла.

[activity_main.xml L2](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_main.xml#L2) · [activity_pc_connect.xml L2](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_pc_connect.xml#L2) · [activity_vk_club.xml L2](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_vk_club.xml#L2) · [PcConnectActivity.kt L569](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/PcConnectActivity.kt#L569) · [Sbs3dDialog.kt L35](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/Sbs3dDialog.kt#L35)

## 05 · P1 · Выбор видео зависит от системного приложения

_Условный риск завершения приложения_

Единственная кнопка на вкладке «Файлы» запускает OpenDocument без обработки ActivityNotFoundException. Если на ТВ-прошивке нет обработчика для video/*, открытие может завершиться исключением. Проверка прав внутри обратного вызова тут не поможет.

**Предложение** — Обработать исключение при запуске. Показать понятное сообщение и предложить «Сеть» либо открытие через установленный файловый менеджер. Вернуть фокус на кнопку.

**Проверка** — На образе без обработчика выбора документов нажать OK. Приложение остаётся доступным. На штатном образе проверить открытие, отмену и возврат в историю.

[FilesFragment.kt L20](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/files/FilesFragment.kt#L20) · [FilesFragment.kt L35](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/files/FilesFragment.kt#L35) · [fragment_files.xml L25](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/fragment_files.xml#L25)

## 06 · P2 · Основной экран 32:9 без USB HID не проходит проверку

_Условие допуска к PC Link_

GlassesPresence исключает дисплей 0. Если прошивка не отдаёт известный USB HID и нет второго экрана, приложение отклонит вход в PC Link. После запуска сессии правило единственного экрана также зависит от USB. Сам плеер при этом умеет измерять основной дисплей.

**Предложение** — Согласовать вход и контроль активной сессии. Учитывать подтверждённый режим единственного экрана. Для неоднозначного 16:9 дать явный выбор и сохранить реакцию на отключение очков.

**Проверка** — Сравнить дисплей 0 с HID и без него. Убедиться, что сеанс жив спустя 8 секунд. Отдельно проверить физическое отключение второго экрана телефона.

[GlassesPresence.kt L48](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/data/glasses/GlassesPresence.kt#L48) · [PcMirrorFragment.kt L221](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/pclink/PcMirrorFragment.kt#L221) · [PcConnectActivity.kt L778](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/PcConnectActivity.kt#L778) · [ExternalPanelPolicy.kt L78](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/ExternalPanelPolicy.kt#L78) · [PlayerActivity.kt L2291](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2291) · [StereoPanel.kt L41](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/StereoPanel.kt#L41)

## 07 · P2 · Пульт требует минимум 228 dp на одной половине

_Расчёт размеров по XML_

У пульта три кнопки шириной 46, 60 и 46 dp. По бокам центральной кнопки ещё по 22 dp. Это 196 dp внутри карточки плюс 32 dp внешних отступов. При панели 220 dp остаётся 188 dp. Не хватает 8 dp даже без дополнительных внутренних полей.

**Предложение** — Измерять доступное место. Сначала уменьшать интервалы и боковые поля, затем менять расположение кнопок. Сохранить удобные зоны нажатия и порядок фокуса.

**Проверка** — Проверить ширины 200, 220, 228 и 300 dp. На обеих сторонах сгиба проверить перемотку, паузу, смену страницы и доступ к кнопке остановки.

[FoldRemoteLayout.kt L38](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/fold/FoldRemoteLayout.kt#L38) · [FoldRemoteLayout.kt L51](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/fold/FoldRemoteLayout.kt#L51) · [activity_remote_control.xml L50](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_remote_control.xml#L50) · [activity_remote_control.xml L124](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_remote_control.xml#L124)

## 08 · P2 · Главная и список источников не учитывают шарнир

_Область поддержки сгиба_

События FoldingFeature подключены у плеера и обоих пультов. Главный экран с вкладками, поле URL и список папок заполняют окно целиком. При разделяющем сгибе или непрозрачной петле часть текста и элементов управления может оказаться на границе.

**Предложение** — Использовать готовый FoldObserver для главной и списков. В режиме книги разнести список и действия по панелям. При горизонтальном сгибе оставить ввод и кнопки в доступной части.

**Проверка** — Проверить вертикальный и горизонтальный сгиб с открытой клавиатурой, затем раскрыть устройство. Сохранить адрес, вкладку, текущую папку и фокус.

[FoldObserver.kt L12](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/fold/FoldObserver.kt#L12) · [FoldPlayerLayout.kt L61](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/fold/FoldPlayerLayout.kt#L61) · [activity_main.xml L39](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_main.xml#L39) · [fragment_network.xml L19](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/fragment_network.xml#L19) · [activity_vk_club.xml L32](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_vk_club.xml#L32)

## 09 · P2 · Панель управления тесная, часть действий скрыта

_Измерение кнопок по XML_

Все семь кнопок верхнего ряда плеера заданы высотой 36 dp. У двух пультов ещё по десять кнопок высотой 44 или 46 dp. Верхняя панель прокручивается по горизонтали со скрытым индикатором. На узком экране трудно обнаружить звук и субтитры.

**Предложение** — Для касания обеспечить зону от 48 × 48 dp. Оставить видимыми возврат, режим 3D и меню остальных действий. Для пульта обеспечить заметную рамку фокуса и прокрутку к выбору.

**Проверка** — Проверить ширину 320 и 360 dp, а также половину внутреннего дисплея. Установить масштаб шрифта 130% и 150%. Проверить длинные названия и русские подписи.

[player_controls_overlay.xml L14](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/player_controls_overlay.xml#L14) · [FoldPlayerLayout.kt L47](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/fold/FoldPlayerLayout.kt#L47) · [activity_remote_control.xml L125](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_remote_control.xml#L125) · [activity_pc_link_remote.xml L178](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_pc_link_remote.xml#L178)

## 10 · P2 · Стрелка вверх может не делать ничего

_Обработка D-pad_

MainActivity перехватывает «Вверх» и возвращает true для первого ряда. На телефоне с нижней навигацией focusActiveTab сразу выходит. На ТВ кнопка добавления ПК считается верхним рядом, хотя находится внизу списка. Из неё фокус уходит прямо на вкладки.

**Предложение** — При нижней навигации передавать событие системе. На ТВ перехватывать его, только когда фокус действительно переместился. Из кнопки добавления сначала идти к доступным ПК.

**Проверка** — Подключить Bluetooth-пульт к телефону. На ТВ сохранить два ПК, перейти на «+», нажать «Вверх», затем пройти список. Повторить при появлении вкладки очков.

[MainActivity.kt L196](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L196) · [MainActivity.kt L334](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L334) · [MainActivity.kt L348](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L348) · [MainActivity.kt L357](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L357) · [fragment_pc_mirror.xml L182](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/fragment_pc_mirror.xml#L182)

## 11 · P2 · Некоторые строки могут открываться со второго раза

_Риск лишнего касания_

В списках VK, Яндекс Диска и Mail строки допускают фокус в сенсорном режиме. Адаптеры назначают обычный обработчик клика. На первом касании строка может только получить фокус. В списке компьютеров этот случай уже учтён.

**Предложение** — Оставить focusable для D-pad, убрать focusableInTouchMode для обычных строк. Проверить аналогичное поведение у кнопки добавления ПК и сохранить доступность с клавиатуры.

**Проверка** — На Android 10 и более новом телефоне нажать по разу на три разные строки. Каждая должна открываться одним касанием. Прокрутка не должна запускать видео.

[item_vk_video.xml L10](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/item_vk_video.xml#L10) · [item_yadisk.xml L10](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/item_yadisk.xml#L10) · [YaDiskActivity.kt L233](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/YaDiskActivity.kt#L233) · [VkClubActivity.kt L220](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/VkClubActivity.kt#L220) · [MailCloudActivity.kt L196](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/MailCloudActivity.kt#L196) · [item_pc_server.xml L2](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/item_pc_server.xml#L2)

## 12 · P2 · При ошибке SMB теряется путь назад

_Порядок операций со стеком папок_

При подъёме из папки B в A код удаляет A из стека до ответа сети. При ошибке обработчик удаляет ещё и корень. В модели со стеком [корень, A] остаётся пустой стек, хотя на экране по-прежнему открыта B. Следующее «Назад» выведет из ресурса.

**Предложение** — Менять текущую папку и стек одной операцией после успешного ответа. Игнорировать устаревшие результаты и не обрабатывать отмену как сетевую ошибку. У DLNA уже есть похожая схема.

**Проверка** — Открыть корень, A, B. Отключить сеть, нажать «Назад», вернуть сеть и повторить. Ожидается A, затем корень. Проверить также отмену запроса логина.

[NetworkFragment.kt L270](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/NetworkFragment.kt#L270) · [NetworkFragment.kt L430](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/NetworkFragment.kt#L430) · [NetworkFragment.kt L445](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/NetworkFragment.kt#L445) · [NetworkFragment.kt L451](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/NetworkFragment.kt#L451) · [NetworkFragment.kt L558](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/network/NetworkFragment.kt#L558)

## 13 · P2 · Подпись формата меняется, изображение — нет

_Прямой вывод 2D_

При локальном 2D плеер выводит видео через SurfaceView. Кнопка пропорций меняет подпись и отправляет настройку только в GL, который в этом режиме скрыт. История сохраняет новое значение, хотя прямой вывод его не применяет.

**Предложение** — В режиме Auto сохранить прямой вывод. Применять выбранные пропорции к контейнеру видео или включать GL только при необходимости. Если режим недоступен, скрывать действие.

**Проверка** — На телефоне без очков открыть обычное видео 16:9. Переключить на 4:3, затем 1:1 и Auto. Проверять границы картинки, а также повторное открытие из истории.

[PlayerActivity.kt L646](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L646) · [PlayerActivity.kt L2604](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2604) · [PlayerActivity.kt L2616](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2616) · [PlayerActivity.kt L2628](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2628) · [PlayerActivity.kt L3353](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L3353)

## 14 · P2 · Просмотренный фильм открывается на финальной отметке

_Сохранение позиции_

Позиция сохраняется без учёта завершения воспроизведения. При выходе после финала в историю может попасть полная длительность. Вкладка «Недавние» передаёт её как явную позицию старта, а плеер выполняет перемотку к концу.

**Предложение** — Для завершённого видео записывать нулевую позицию повтора и отдельный признак просмотра. При чтении старых записей корректировать позицию, равную длительности.

**Проверка** — Досмотреть ролик до конца и открыть заново. Ожидается начало. Выйти на середине и открыть повторно. Ожидается продолжение с сохранённого места.

[PlayerActivity.kt L1168](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1168) · [PlayerActivity.kt L2329](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2329) · [RecentFragment.kt L54](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/recent/RecentFragment.kt#L54)

## 15 · P2 · После сбоя воспроизведения нет понятного повтора

_Восстановление после ошибки_

Ошибку получения ссылки приложение показывает. После передачи источника в ExoPlayer нет своего onPlayerError и явного сценария восстановления для пульта. По интерфейсу трудно отличить недоступный файл от обрыва сети или ошибки декодера.

**Предложение** — Показывать причину и доступные действия на активном экране. Для сети дать повтор с сохранением позиции, для просроченной ссылки получить новую, для файла предложить повторный выбор.

**Проверка** — Смоделировать отключение SMB во время просмотра, истёкшую ссылку и неподдерживаемый файл. На экране и пульте должна быть понятная причина и доступный выход.

[PlayerActivity.kt L873](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L873) · [PlayerActivity.kt L1155](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1155) · [PlayerActivity.kt L1219](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1219) · [PlayerActivity.kt L1353](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L1353) · [activity_player.xml L23](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/activity_player.xml#L23)

## 16 · P2 · Название предыдущего ролика может попасть в историю

_Асинхронная работа с метаданными_

Поток извлечения названия может вернуть результат после смены фильма. Тогда старый заголовок запишется в историю нового видео. В отличие от сетевого извлечения, здесь нет проверки sourceGeneration.

**Предложение** — Проверить поколение и URI. Освободить retriever в finally. Запросы DISPLAY_NAME в плеере и истории перенести в фоновый поток.

**Проверка** — Задержать метаданные A, открыть B. Заголовок и история B должны остаться верными после ответа A. Проверить с медленным провайдером.

[PlayerActivity.kt L736](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L736) · [PlayerActivity.kt L852](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L852) · [PlayerActivity.kt L891](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L891) · [PlayerActivity.kt L2653](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2653) · [PlayerActivity.kt L2896](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L2896) · [RecentStore.kt L113](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/data/RecentStore.kt#L113)

## 17 · P2 · В предупреждении остаётся исходная ссылка

_Диагностика релизной сборки_

При неудачном извлечении потока PlayerActivity передаёт в Log.w исходный URI. В нём могут быть временная подпись или параметры доступа. Правила R8 удаляют информационные сообщения, но сохраняют предупреждения. В проекте уже есть функция redactUrl.

**Предложение** — Использовать безопасное представление ссылки и исключить содержимое ответов из предупреждений. Если секрет расположен в самом пути, ограничиться именем сервиса и кодом ошибки.

**Проверка** — На тестовой ссылке с вымышленным маркером вызвать ошибку. Проверить, что в сообщениях релизной сборки нет маркера, параметров ссылки и содержимого ответа.

[PlayerActivity.kt L873](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/player/PlayerActivity.kt#L873) · [LogSafe.kt L10](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/util/LogSafe.kt#L10) · [YaDiskApi.kt L88](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/util/YaDiskApi.kt#L88) · [MailCloudApi.kt L98](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/util/MailCloudApi.kt#L98) · [proguard-rules.pro L39](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/proguard-rules.pro#L39)

## 18 · P3 · Первый экран не предлагает открыть видео

_Рекомендация по интерфейсу_

При обычном чистом запуске первой идёт вкладка «Недавние». Для пустой истории показан только текст. Одновременно MainActivity пытается загрузить отсутствующую модель глубины, даже если пользователь собирается смотреть локальный файл в 2D.

**Предложение** — Добавить в пустое состояние «Открыть видео» и «Сеть». На тарифицируемой сети предложить загрузку модели при первом выборе 2D в 3D. На безлимитной оставить фоновую подготовку.

**Проверка** — Очистить данные тестовой установки. С пульта открыть локальный ролик из пустой истории. Проверить первый запуск без сети и с лимитом трафика.

[MainPages.kt L11](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/MainPages.kt#L11) · [fragment_recent.xml L15](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/res/layout/fragment_recent.xml#L15) · [RecentFragment.kt L142](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/ui/recent/RecentFragment.kt#L142) · [MainActivity.kt L229](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L229) · [MainActivity.kt L284](https://github.com/Xandir150/Xplayer2/blob/b8304036d081360c2cfc9632e996057adcd38fa0/app/src/main/java/com/teleteh/xplayer2/MainActivity.kt#L284)
