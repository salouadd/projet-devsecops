package com.banking.corebanking.account;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Comptes techniques de la banque (CONTRAT.md §10.3).
 *
 * <p>Compte « SEPA sortant » : un virement SEPA ou instantané vers une autre banque est un virement Core Banking
 * du compte du client vers ce compte. L'argent ne disparaît donc jamais du grand livre : il attend sur ce compte
 * le règlement interbancaire. Si la banque destinataire rejette le virement, Payments le rembourse depuis ce compte.
 *
 * <p>Compte « coffres » (MAD) : l'argent mis de côté dans les coffres du Financial Coach. Mettre dans un coffre =
 * virement du client vers ce compte ; reprendre = virement de ce compte vers le client. Le Coach tient le détail
 * par coffre ; la somme des coffres ne dépasse jamais le solde de ce compte.
 *
 * <p>Ces comptes sont créés au démarrage s'ils n'existent pas. Ils appartiennent au client technique {@link #BANK_CUSTOMER_ID},
 * qu'aucun utilisateur d'Identity ne peut avoir : aucun client ne peut les lire ni les débiter.
 */
@Component
public class TechnicalAccounts implements ApplicationRunner {

    /** « Client » propriétaire des comptes techniques. Identity génère des UUID v4 aléatoires, jamais celui-ci. */
    public static final UUID BANK_CUSTOMER_ID = new UUID(0L, 0L);

    private static final Logger log = LoggerFactory.getLogger(TechnicalAccounts.class);

    private final AccountRepository accountRepository;
    private final String sepaOutgoingAccountNumber;
    private final String vaultsAccountNumber;

    public TechnicalAccounts(AccountRepository accountRepository,
                             @Value("${banking.technical-accounts.sepa-outgoing}") String sepaOutgoingAccountNumber,
                             @Value("${banking.technical-accounts.vaults}") String vaultsAccountNumber) {
        this.accountRepository = accountRepository;
        this.sepaOutgoingAccountNumber = AccountService.normalizeAccountNumber(sepaOutgoingAccountNumber);
        this.vaultsAccountNumber = AccountService.normalizeAccountNumber(vaultsAccountNumber);
    }

    @Override
    public void run(ApplicationArguments args) {
        createIfMissing(sepaOutgoingAccountNumber, CurrencyCode.EUR);
        createIfMissing(vaultsAccountNumber, CurrencyCode.MAD);
    }

    private void createIfMissing(String accountNumber, CurrencyCode currency) {
        if (accountNumber.isEmpty() || accountRepository.existsByAccountNumber(accountNumber)) {
            return;
        }
        try {
            accountRepository.save(new Account(accountNumber, BANK_CUSTOMER_ID, AccountType.CHECKING, currency));
            log.info("Technical account created: {} ({})", accountNumber, currency);
        } catch (DataIntegrityViolationException alreadyCreatedByAnotherInstance) {
            // Deux instances démarrées en même temps : l'autre l'a créé, rien à faire
        }
    }
}
