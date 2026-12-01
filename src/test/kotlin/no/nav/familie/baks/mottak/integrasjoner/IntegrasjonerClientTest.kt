package no.nav.familie.baks.mottak.integrasjoner

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.put
import com.github.tomakehurst.wiremock.client.WireMock.serverError
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig
import io.mockk.mockk
import no.nav.familie.kontrakter.felles.Ressurs
import no.nav.familie.kontrakter.felles.Tema
import no.nav.familie.kontrakter.felles.arbeidsfordeling.Enhet
import no.nav.familie.kontrakter.felles.journalpost.Journalpost
import no.nav.familie.kontrakter.felles.journalpost.Journalposttype
import no.nav.familie.kontrakter.felles.journalpost.Journalstatus
import no.nav.familie.kontrakter.felles.jsonMapper
import no.nav.familie.kontrakter.felles.oppgave.OppgaveResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.core.io.ClassPathResource
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClient
import java.net.URI

@Tag("integration")
class IntegrasjonerClientTest {
    private val wiremockServer = WireMockServer(wireMockConfig().dynamicPort())
    private lateinit var journalpostClient: JournalpostClient
    private lateinit var arbeidsfordelingClient: ArbeidsfordelingClient
    private lateinit var dokarkivClient: DokarkivClient
    private lateinit var oppgaveClient: OppgaveClient
    private lateinit var baksVersjonertSøknadClient: BaksVersjonertSøknadClient
    private val journalpost = Journalpost("123", Journalposttype.I, Journalstatus.MOTTATT)

    @BeforeEach
    fun setUp() {
        wiremockServer.start()
        val integrasjonGcpUri = URI.create("${wiremockServer.baseUrl()}/gcp")
        val restClient = RestClient.builder().defaultHeader("Authorization", "Bearer test-gcp").build()
        journalpostClient = JournalpostClient(integrasjonGcpUri, restClient)
        arbeidsfordelingClient = ArbeidsfordelingClient(integrasjonGcpUri, restClient)
        dokarkivClient = DokarkivClient(integrasjonGcpUri, restClient)
        oppgaveClient = OppgaveClient(integrasjonGcpUri, restClient, mockk())
        baksVersjonertSøknadClient = BaksVersjonertSøknadClient(integrasjonGcpUri, restClient)
    }

    @AfterEach
    fun tearDown() {
        wiremockServer.stop()
    }

    @Test
    fun `alle integrasjonsklientene bruker GCP med testtoken`() {
        val journalpostSti = "/gcp/journalpost?journalpostId=123"
        val arbeidsfordelingSti = "/gcp/arbeidsfordeling/enhet/KON"
        val ferdigstillSti = "/gcp/arkiv/v2/123/ferdigstill?journalfoerendeEnhet=9999"
        val oppgaveSti = "/gcp/oppgave/opprett"
        val barnetrygdSti = "/gcp/baks/versjonertsoknad/ba/123"
        val kontantstøtteSti = "/gcp/baks/versjonertsoknad/ks/123"

        wiremockServer.stubFor(get(urlEqualTo(journalpostSti)).willReturn(okJson(journalpostResponse())))
        wiremockServer.stubFor(
            post(urlEqualTo(arbeidsfordelingSti)).willReturn(
                okJson(jsonMapper.writeValueAsString(Ressurs.success(listOf(Enhet("9999", "Testenhet"))))),
            ),
        )
        wiremockServer.stubFor(put(urlEqualTo(ferdigstillSti)).willReturn(okJson(jsonMapper.writeValueAsString(Ressurs.success("OK")))))
        wiremockServer.stubFor(
            post(urlEqualTo(oppgaveSti)).willReturn(okJson(jsonMapper.writeValueAsString(Ressurs.success(OppgaveResponse(123))))),
        )
        wiremockServer.stubFor(get(urlEqualTo(barnetrygdSti)).willReturn(okJson(hentResponsFraFil("versjonertBarnetrygdSøknadV9.json"))))
        wiremockServer.stubFor(get(urlEqualTo(kontantstøtteSti)).willReturn(okJson(hentResponsFraFil("versjonertKontantstøtteSøknadV6.json"))))

        assertThat(journalpostClient.hentJournalpost("123").journalpostId).isEqualTo("123")
        assertThat(arbeidsfordelingClient.hentBehandlendeEnhetPåIdent("test-ident", Tema.KON, null).enhetId).isEqualTo("9999")
        dokarkivClient.ferdigstillJournalpost("123")
        assertThat(
            oppgaveClient
                .opprettVurderLivshendelseOppgave(
                    OppgaveVurderLivshendelseDto("test-aktor", "Testoppgave", "test-sak", Tema.BAR, null),
                ).oppgaveId,
        ).isEqualTo(123)
        assertThat(baksVersjonertSøknadClient.hentVersjonertBarnetrygdSøknad("123").barnetrygdSøknad.kontraktVersjon).isEqualTo(9)
        assertThat(baksVersjonertSøknadClient.hentVersjonertKontantstøtteSøknad("123").kontantstøtteSøknad.kontraktVersjon).isEqualTo(6)

        listOf(journalpostSti, arbeidsfordelingSti, ferdigstillSti, oppgaveSti, barnetrygdSti, kontantstøtteSti).forEach { sti ->
            wiremockServer.verify(1, anyRequestedFor(urlEqualTo(sti)).withHeader("Authorization", equalTo("Bearer test-gcp")))
        }
        wiremockServer.verify(6, anyRequestedFor(anyUrl()))
    }

    @Test
    fun `skal ikke falle tilbake til FSS når et kall til GCP feiler`() {
        wiremockServer.stubFor(get(urlEqualTo("/gcp/journalpost?journalpostId=123")).willReturn(serverError()))
        wiremockServer.stubFor(get(urlEqualTo("/fss/journalpost?journalpostId=123")).willReturn(okJson(journalpostResponse())))

        val feil = assertThrows<IllegalStateException> { journalpostClient.hentJournalpost("123") }

        assertThat(feil.cause).isInstanceOf(HttpServerErrorException::class.java)
        wiremockServer.verify(
            1,
            getRequestedFor(urlEqualTo("/gcp/journalpost?journalpostId=123")).withHeader("Authorization", equalTo("Bearer test-gcp")),
        )
        wiremockServer.verify(0, getRequestedFor(urlEqualTo("/fss/journalpost?journalpostId=123")))
    }

    private fun journalpostResponse(): String = jsonMapper.writeValueAsString(Ressurs.success(journalpost))

    private fun hentResponsFraFil(filnavn: String): String = ClassPathResource("testdata/$filnavn").inputStream.bufferedReader().use { it.readText() }
}
