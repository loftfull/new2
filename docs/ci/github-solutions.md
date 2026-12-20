# Три сбоя сборки и решения, которые взяты с GitHub

Сборка на GitHub Actions падала трижды, и каждый раз по-своему. Ниже —
что именно ломалось, чем это подтверждено и какое готовое решение взято.
Все три решения описаны в самом workflow, а не только здесь.

| # | Что ломалось | Чем подтверждено | Решение |
|---|---|---|---|
| 1 | `android-actions/setup-android@v3` не ставил SDK | run `50012080889` | SDK ставится из собственного индекса пакетов Google |
| 2 | Валидатор отклонял workflow | run `50588231200` | Путь пишется константой, `$RUNNER_TEMP` — только внутри шага |
| 3 | `kotlinc` образа runner'а принимался за компилятор | run `50589176074` | Launcher разрешается в `kotlin-compiler.jar`, компилятор закреплён |

---

## 1. Стороннее действие не могло поставить Android SDK

**Симптом.** Run `50012080889` остановился на `android-actions/setup-android@v3`.
Gradle, Robolectric, сборка и проверка содержимого APK не запускались ни разу.

**Чем подтверждено.** Открытые issue самого действия:

- [#369 — Expand-Archive Fails](https://github.com/android-actions/setup-android/issues/369)
- [#362 — SDK location not found](https://github.com/android-actions/setup-android/issues/362)
- [#378 — UnsupportedClassVersionError: AndroidLocationsProvider (class file version 55.0)](https://github.com/android-actions/setup-android/issues/378)
- [#546 — Missing build-tools package](https://github.com/android-actions/setup-android/issues/546)

**Решение.** Действие удалено. Командные инструменты берутся из
[официального индекса пакетов Google](https://dl.google.com/android/repository/repository2-3.xml):

1. `tools/ci/android_sdk_url.py` читает индекс и возвращает архив
   `cmdline-tools;latest` для Linux;
2. workflow распаковывает его в `/tmp/android-sdk/cmdline-tools/latest`;
3. `sdkmanager` ставит `platform-tools`, `platforms;android-37` и
   `build-tools;37.0.0`.

**Почему это то же, что делало действие.** Действие качает тот же архив из
того же индекса. Разница в другом: номер версии не написан вручную, а
прочитан из индекса, поэтому версия, которую Google отозвал, сборку не
ломает.

**Проверка.** Шаг `Install the Android SDK` прошёл в run `50589560400`,
отчёт об установленном SDK сохраняется в артефакт.

**Ограждение.** `tools/visual_qa/tests/test_android_sdk_url_contract.py` —
6 контрактов на resolver и на workflow: индекс, версия Linux, отсутствие
`android-actions/setup-android`, путь SDK и APK в артефакте.

---

## 2. Валидатор отклонял сам workflow

**Симптом.** Run `50588231200` не стартовал: GitHub отклонил файл workflow
до того, как задача была создана.

**Чем подтверждено.** Официальная таблица **Context availability** в
[Contexts reference](https://docs.github.com/en/actions/reference/workflows-and-actions/contexts#context-availability):

| Workflow key | Context |
|---|---|
| `jobs.<job_id>.env` | `github, needs, strategy, matrix, vars, secrets, inputs` |

Контекста `runner` в списке для `jobs.<job_id>.env` нет — поэтому
`${{ runner.temp }}` там и недопустим. `runner` разрешён в
`jobs.<job_id>.container.env.<env_id>` и внутри шагов. Каталог runner'а
доступен внутри шага как переменная по умолчанию `RUNNER_TEMP`, а не как
контекст.

**Решение.** Путь написан константой (`/tmp/android-sdk`, `/tmp/kotlin`),
а внутри шагов временные файлы пишутся в `$RUNNER_TEMP`.

**Ограждение.** Контракт падает, если `runner.temp` вернётся в workflow.

---

## 3. Launcher образа runner'а принимался за компилятор

**Симптом.** В run `50589176074` Python-гейт показал два падения:
`the lifted rules do not compile` и `the trial test does not compile`.

**Чем подтверждено.** Образ runner'а несёт Kotlin: в readme
[actions/runner-images](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md)
для Ubuntu 24.04 указана строка `Kotlin 2.4.21`. То есть на `PATH` есть
`kotlinc` — а это shell-скрипт, а не компилятор. Harness запускает
компилятор как `java -cp <jar> org.jetbrains.kotlin.cli.jvm.K2JVMCompiler`,
поэтому jar'а в classpath не было, и компилятор не стартовал.

**Решение.**

1. `tools/trials/production_kotlin.py`: launcher разрешается в
   `kotlin-compiler.jar` своей дистрибуции (`lib/kotlin-compiler.jar`),
   а launcher без jar'а считается отсутствием компилятора — гейт тогда
   пропускает машину, на которой компилятора нет, вместо того чтобы падать.
2. Workflow ставит официальный пакет `kotlin-compiler` из npm **до** гейта
   и называет jar в `KOTLIN_COMPILER_JAR`. Версия не зависит от образа
   runner'а.

**Проверка.** В run `50589560400` шаги `Visual QA and production-reachability
tests` и `Trial the routing of thirty live links` прошли.

**Ограждение.** `tools/visual_qa/tests/test_link_trial_contract.py`
закрепляет и разрешение launcher'а, и порядок шагов.

---

## 4. Падение нельзя было прочитать

**Симптом.** Лог упавшего шага виден только в веб-интерфейсе Actions, а он
просит войти. В checks pull request'а было видно лишь
`Process completed with exit code 1` — ни имени теста, ни причины, ни версии
интерпретатора.

**Решение.** Вывод прогона сохраняется в `build/visual-qa/pytest-output.txt`,
а `tools/ci/annotate_pytest_failure.py` копирует падение в аннотации
check'а, которые отдаёт API checks. Аннотации run `50589176074` назвали
оба упавших теста, интерпретатор (Python 3.13.18) и версию numpy (2.5.5) —
так и нашёл третью неисправность.

**Ограждение.** `tools/visual_qa/tests/test_ci_failure_annotation.py` — 9
контрактов на разбор вывода, окружение и экранирование сообщений.
