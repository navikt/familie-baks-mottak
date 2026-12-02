package no.nav.familie.baks.mottak.config.featureToggle

enum class FeatureToggle(
    val navn: String,
) {
    // Release
    BRUK_AUTOMATISK_BEHANDLING_ÅRSAK("familie-baks-mottak.bruk-automatisk-behandling-aarsak"),
    TILLAT_AUTOMATISK_JOURNALFORING_ENHET_4863_I_PREPROD(
        "familie-baks-mottak.tillat-automatisk-journalforing-enhet-4863-i-preprod",
    ),
}
