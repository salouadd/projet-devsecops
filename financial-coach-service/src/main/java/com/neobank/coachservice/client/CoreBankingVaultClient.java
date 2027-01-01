package com.neobank.coachservice.client;

import com.neobank.coachservice.exception.VaultTransferRefusedException;
import com.neobank.coachservice.web.TraceIdFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Mouvements d'argent des coffres dans Core Banking, seule source de vérité des soldes (CONTRAT.md §4.7 et §5).
 *
 * <ul>
 *   <li>ajout : virement du compte du client vers le compte des coffres, avec le JWT du client (Core Banking vérifie
 *       que le compte est le sien) ;</li>
 *   <li>retrait : virement du compte des coffres vers le compte du client, avec le compte de service du Coach, que
 *       Core Banking limite au compte des coffres.</li>
 * </ul>
 */
@Component
public class CoreBankingVaultClient {

    /** Compte vu par son propriétaire (GET /api/v1/accounts/by-number/{n}). */
    public record CoreAccount(UUID id, String accountNumber, UUID customerId, String currency, String status) {}

    private record CoreTransfer(UUID id) {}

    private record TransferByNumber(String sourceAccountNumber, String destinationAccountNumber, BigDecimal amount,
                                    String description) {}

    private record CoreError(String code) {}

    private final RestClient rest;
    private final String vaultsAccount;
    private final String serviceUsername;
    private final String servicePassword;

    @Autowired
    public CoreBankingVaultClient(
            @Value("${services.transaction-service.base-url}") String baseUrl,
            @Value("${services.vaults.account-number}") String vaultsAccount,
            @Value("${services.vaults.service-username}") String serviceUsername,
            @Value("${services.vaults.service-password}") String servicePassword) {
        this(RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory()),
                vaultsAccount, serviceUsername, servicePassword);
    }

    /** Pour les tests : builder déjà lié à un faux serveur. */
    CoreBankingVaultClient(RestClient.Builder builder, String vaultsAccount, String serviceUsername,
                           String servicePassword) {
        this.rest = builder.defaultHeader(HttpHeaders.USER_AGENT, "financial-coach-service")
                .requestInterceptor(TraceIdFilter.propagate()).build();
        this.vaultsAccount = vaultsAccount;
        this.serviceUsername = serviceUsername;
        this.servicePassword = servicePassword;
    }

    private static SimpleClientHttpRequestFactory requestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return factory;
    }

    /** Sans compte de service, un client ne pourrait jamais récupérer son argent : aucun mouvement n'est accepté. */
    public boolean isConfigured() {
        return servicePassword != null && !servicePassword.isBlank();
    }

    /** Compte du client ; vide s'il n'existe pas ou n'est pas à lui. */
    public Optional<CoreAccount> findAccount(String accountNumber, String userToken) {
        try {
            return Optional.ofNullable(rest.get()
                    .uri("/api/v1/accounts/by-number/{n}", accountNumber)
                    .headers(h -> h.setBearerAuth(userToken))
                    .retrieve()
                    .body(CoreAccount.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        }
    }

    /** Ajout au coffre : du compte du client vers le compte des coffres. Idempotent sur la clé. */
    public UUID moveToVaults(String customerAccount, BigDecimal amount, String description, String key, String userToken) {
        return transfer(new TransferByNumber(customerAccount, vaultsAccount, amount, description), key,
                h -> h.setBearerAuth(userToken));
    }

    /** Retrait : du compte des coffres vers le compte du client. Idempotent sur la clé. */
    public UUID returnFromVaults(String customerAccount, BigDecimal amount, String description, String key) {
        return transfer(new TransferByNumber(vaultsAccount, customerAccount, amount, description), key,
                h -> h.setBasicAuth(serviceUsername, servicePassword));
    }

    /** Virement déjà fait avec cette clé ? Vide = Core Banking affirme qu'il n'existe pas. */
    public Optional<UUID> findTransfer(String key) {
        try {
            return Optional.ofNullable(rest.get()
                            .uri("/api/v2/transfers/by-idempotency-key/{key}", key)
                            .headers(h -> h.setBasicAuth(serviceUsername, servicePassword))
                            .retrieve()
                            .body(CoreTransfer.class))
                    .map(CoreTransfer::id);
        } catch (HttpClientErrorException.NotFound notFound) {
            if (!"NOT_FOUND".equals(code(notFound))) {
                throw notFound;   // 404 d'un autre composant (route absente...) : ne prouve rien
            }
            return Optional.empty();
        }
    }

    /**
     * @throws VaultTransferRefusedException refus certain, rien n'a bougé
     * @throws org.springframework.web.client.RestClientException résultat inconnu (délai, 5xx, 401, conflit...)
     */
    private UUID transfer(TransferByNumber body, String key, Consumer<HttpHeaders> auth) {
        try {
            CoreTransfer done = rest.post()
                    .uri("/api/v2/transfers/by-account-number")
                    .headers(auth)
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(CoreTransfer.class);
            if (done == null || done.id() == null) {
                throw new org.springframework.web.client.RestClientException("Réponse de Core Banking sans identifiant");
            }
            return done.id();
        } catch (HttpClientErrorException e) {
            String code = code(e);
            // Seuls ces codes prouvent que rien n'a bougé. Tout le reste est traité comme un résultat inconnu.
            switch (code) {
                case "INSUFFICIENT_FUNDS", "ACCOUNT_NOT_ACTIVE", "CURRENCY_MISMATCH", "NOT_FOUND" ->
                        throw new VaultTransferRefusedException(code);
                default -> throw e;
            }
        }
    }

    private static String code(HttpClientErrorException e) {
        try {
            CoreError error = e.getResponseBodyAs(CoreError.class);
            return error == null || error.code() == null ? "" : error.code();
        } catch (RuntimeException unreadable) {
            return "";
        }
    }
}
