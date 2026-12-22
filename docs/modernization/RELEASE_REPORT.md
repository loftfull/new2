[0.101.31 · изменения и результаты испытаний](0.101.31/REPORT.md) · [Состояние всех 36 разделов](0.101.31/TRACE.md)

---

[Предыдущая проверочная сборка 0.101.30, статус требований и результаты испытаний](0.101.30/REPORT.md)

---

# Knowledge Hub 0.101.26-recovery

[Скачать APK на прежней странице](https://knowledge-hub-recovery-download.vladimir-liviy.chatgpt.site/ai-intelligence-2) · [Черновик PR №22](https://github.com/loftfull/new2/pull/22) · [Только изменения приложения](https://github.com/loftfull/new2/compare/de0496ac84778377e3dfae52511f9023dead028b...63938852e5d18ba684c60f291a03bc506fa9e93a)

Рабочая ветка feat/unified-material-intelligence-5. База de0496ac84778377e3dfae52511f9023dead028b, коммит кода APK 63938852e5d18ba684c60f291a03bc506fa9e93a. Следующий коммит содержит документы и контрольные материалы. В [списке изменений](CHANGED_FILES.txt) 28 файлов кода, конфигурации и тестов. Слияния не было.

Исправлена потеря облачного OCR между историей задач, каталогом и чатом. Новые ответы сохраняются по точному вложению. Старые можно проверить в истории и применить, если нет активной версии. Исправленная пользователем запись открывается при повторном входе. Ограничения цены, доступности и контекста проверяются при выборе модели. Полный объём 5.0 остаётся в работе.

## Проверка поставки

- PASS — сборка assembleRelease, versionCode 153, Android 8.0+, ARM64 и ARMv7. Файл /workspace/artifacts/kh-umi-026/Knowledge-Hub-0.101.26.apk. Размер 129 377 806 байт.
- PASS — apksigner v2. Отпечаток сертификата совпадает с 0.101.25. Выполнены zipalign -c -P 16 4 и verify_recovery_apk.py. Архивов восстановления владельца нет.
- PASS — опубликована версия страницы 112, исходники страницы a53c0c54773e3a03ff0550574efeef6565d37676. Через имеющийся доступ проверены адрес, загрузчик, восемь частей, выполнение логики кнопки и побайтовое совпадение. [Подтверждение](published-verification.txt) и [SHA-256](SHA256SUMS). Режим доступа сохранён.
- PASS — [238 уникальных проверок JVM](JVM_RESULTS.txt), включая два повторных запуска со входными файлами. [Три проверки эмулятора](ANDROID_RESULTS.txt) на промежуточной отладочной сборке x86_64.
- NOT RUN — установка готового ARM APK на физический смартфон. Провайдеры с реальными ключами не вызывались.

## Материалы проверки

[Трассировка](REQUIREMENTS_TRACEABILITY.md) · [Функциональные проверки и границы](FUNCTIONAL_ACCEPTANCE.md) · [Визуальное сравнение](VISUAL_ACCEPTANCE.md) · [Независимый разбор](INDEPENDENT_REVIEW.md) · [Производительность](PERFORMANCE_REPORT.md) · [Ограничения](KNOWN_LIMITATIONS.md)

[Первичный аудит](BASELINE_AUDIT.md) · [До](ARCHITECTURE_BEFORE.md) · [После](ARCHITECTURE_AFTER.md) · [Профиль материала](MATERIAL_INTELLIGENCE.md) · [Настройка и выбор модели](AI_ROUTING_POLICY.md) · [Реестр](MODEL_REGISTRY.md) · [Конфиденциальность](SECURITY_REVIEW.md) · [Обновление и откат](DATA_MIGRATION.md)

[Обзор открытых проектов](GITHUB_RESEARCH.md) · [Лицензии](OPEN_SOURCE_LICENSES.md) · [Дизайн](DESIGN_SYSTEM.md) · [Визуальный контракт](VISUAL_REFERENCE_LOCK.md)
