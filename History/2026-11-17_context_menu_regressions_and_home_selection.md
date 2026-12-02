# Контекстне меню та перевірка вибору HOME — 17.11.2026

Локальні виправлення в `native-parity/`, без встановлення на пристрій, зміни HOME, commit або release.

- Початкове відпускання довгого OK поглинається незалежно від тривалості; наступний окремий натиск виконує дію. Скасований натиск не виконує дію.
- HOME та ambient закривають контекстне меню і без активної панелі. Закриття для переходу або lifecycle не ставить відкладений запит повернення фокусу на стару картку.
- Після переміщення/відкріплення картки з контекстного меню відновлюються навігаційні зв'язки дока та верхніх кнопок.
- У порядку обраного останній рядок отримує фокус на кнопку видалення, коли обидві стрілки недоступні.
- `HomeScreenSetup` перевіряє фактичний статус після повернення з RoleManager або системних налаштувань. Невдалий вибір показує повідомлення та пропонує відкрити системні HOME settings; відмова не запускає автоматичні повторні спроби.
- Системна назва native-застосунку: **Naruto · Коноха · Native**, щоб відрізняти від WebView `ua.konoha.tv`. Package native залишається `ua.konoha.tv.nativeparity`; версію не підвищували.

Попередній код ігнорував результат запиту HOME та використовував таку саму назву для двох різних пакетів. Це підтверджені недоліки локального сценарію; причина незбереження вибору на конкретному TV без live-діагностики не підтверджена. Звичайний запит системного вибору не є доказом зміни default HOME.

Перевірка: `testDebugUnitTest lintDebug assembleDebug`, offline, ASCII staging; **121 tests, 0 failures/errors/skipped; lint 0 Error/Fatal, 33 Warning; assembleDebug PASS**. Усі 161 файли source/test звірені зі staging. Програмні native-прев'ю меню перевірені на 963×541 та 1920×1080; усі сім дій видимі. Це не перевірка GPU, фізичного пульта або фактичної зміни HOME.

Докази: `native-parity/verification/20261117-context-home-fixes/result.json`, XML тестів, lint, build log і два PNG.

Окремий APK-кандидат: `native-parity/releases/KonohaNative-1.1.0-home-fixes-debug.apk`.

API: [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager#createRequestRoleIntent(java.lang.String)), [HOME settings](https://developer.android.com/reference/android/provider/Settings#ACTION_HOME_SETTINGS). Результат запиту додатково звіряється зі статусом системи.
