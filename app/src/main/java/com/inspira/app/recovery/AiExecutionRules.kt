package com.inspira.app.recovery

internal enum class AiExecutionMode(val label: String) {
    Automatic("Автоматически"),
    Quality("Качество"),
    Fast("Быстро"),
    Free("Бесплатно"),
    Private("Конфиденциально"),
}

internal data class AiExecutionRules(
    val mode: AiExecutionMode = AiExecutionMode.Automatic,
    val cloudAllowed: Boolean = true,
    val zeroCost: Boolean = false,
    val reserveAllowed: Boolean = true,
    val chooseAcrossConnections: Boolean = false,
    val paidDaily: Int = 0,
    val paidMonthly: Int = 0,
) {
    val requiresFree get() = zeroCost || mode == AiExecutionMode.Free
    val allowsCloud get() = cloudAllowed && mode != AiExecutionMode.Private

    val paidEnabled get() = paidDaily > 0 && paidMonthly > 0 && !requiresFree && allowsCloud

    // The effective policy follows the actual
    // recipient (including an approved alternate connection), not the active provider.
    fun forRequest(requireZeroPrice: Boolean): AiExecutionRules =
        if (requireZeroPrice && !requiresFree) copy(zeroCost = true) else this

    fun verifyCloud(provider: RecoveryAiProvider) {
        if (!allowsCloud) throw RecoveryAiServiceException(
            "Облачная обработка выключена. Для OCR и видео доступны локальные инструменты.",
        )
        if (requiresFree && provider != RecoveryAiProvider.OpenRouter) throw RecoveryAiServiceException(
            "Для этого подключения нельзя гарантировать нулевую цену. Выберите OpenRouter Free.",
        )
    }
}
