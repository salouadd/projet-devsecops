package com.neobank.coachservice.client;

import com.neobank.coachservice.exception.VaultTransferRefusedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Qui paie, avec quelle identité, et quelles réponses prouvent que rien n'a bougé. */
class CoreBankingVaultClientTest {

    private static final String BASE = "http://core";
    private static final String TRANSFERS = BASE + "/api/v2/transfers/by-account-number";

    private MockRestServiceServer server;
    private CoreBankingVaultClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CoreBankingVaultClient(builder, "NEOBANK-VAULTS", "coach-service", "secret");
    }

    @Test
    void ajout_avecLeJwtDuClient_retrait_avecLeCompteDeService() {
        UUID id = UUID.randomUUID();
        server.expect(requestTo(TRANSFERS))
                .andExpect(header("Authorization", "Bearer client-jwt"))
                .andExpect(header("Idempotency-Key", "vault-1"))
                .andExpect(jsonPath("$.sourceAccountNumber").value("FR76A"))
                .andExpect(jsonPath("$.destinationAccountNumber").value("NEOBANK-VAULTS"))
                .andRespond(withSuccess("{\"id\":\"" + id + "\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRANSFERS))
                .andExpect(header("Authorization", "Basic "
                        + Base64.getEncoder().encodeToString("coach-service:secret".getBytes())))
                .andExpect(jsonPath("$.sourceAccountNumber").value("NEOBANK-VAULTS"))
                .andExpect(jsonPath("$.destinationAccountNumber").value("FR76A"))
                .andRespond(withSuccess("{\"id\":\"" + id + "\"}", MediaType.APPLICATION_JSON));

        assertThat(client.moveToVaults("FR76A", BigDecimal.TEN, "d", "vault-1", "client-jwt")).isEqualTo(id);
        assertThat(client.returnFromVaults("FR76A", BigDecimal.TEN, "d", "vault-2")).isEqualTo(id);
        server.verify();
    }

    @Test
    void soldeInsuffisant_estUnRefusCertain() {
        server.expect(requestTo(TRANSFERS)).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON).body("{\"code\":\"INSUFFICIENT_FUNDS\"}"));
        assertThatThrownBy(this::move).isInstanceOf(VaultTransferRefusedException.class);
    }

    @Test
    void erreurServeur_jetonRefuse_ouConflitDeCle_resultatInconnu() {
        for (HttpStatus status : new HttpStatus[]{HttpStatus.BAD_GATEWAY, HttpStatus.UNAUTHORIZED, HttpStatus.CONFLICT}) {
            server.reset();
            server.expect(requestTo(TRANSFERS)).andRespond(withStatus(status)
                    .contentType(MediaType.APPLICATION_JSON).body("{\"code\":\"CONFLICT\"}"));
            assertThatThrownBy(this::move).isInstanceOf(RestClientException.class);
        }
    }

    @Test
    void recherche_seulUn404DeCoreBankingProuveLAbsence() {
        String url = BASE + "/api/v2/transfers/by-idempotency-key/vault-1";
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON).body("{\"code\":\"NOT_FOUND\"}"));
        assertThat(client.findTransfer("vault-1")).isEmpty();

        server.reset();
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.findTransfer("vault-1")).isInstanceOf(RestClientException.class);
    }

    private void move() {
        client.moveToVaults("FR76A", BigDecimal.TEN, "d", "vault-1", "client-jwt");
    }
}
