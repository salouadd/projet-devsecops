# Analyse MobSF : Tadbir 1.0.107 (Android)

**Résultat : 77/100, aucune faille confirmée dans les alertes.** MobSF signale une seule alerte « high », et c'est un faux positif venant d'une bibliothèque AndroidX. Le principal point ouvert, la confirmation biométrique des virements non vérifiée par le serveur, n'est pas visible par MobSF.

| | |
|---|---|
| Date | 31/12/2026 |
| Outil | MobSF 4.4.3, en local, analyse **statique** uniquement |
| Fichier | `neobank-1.0.107.apk` (dossier Téléchargements), 3,53 Mo |
| SHA-256 | `0aaf79e7471a666b828bf63862bde6af28f41270e53295332487be34dedf52fa` |
| Package | `com.neobank.mobile`, `versionCode` 107, `minSdk` 26, `targetSdk` 35 |

> **Attention, deux APK différents portent le numéro 1.0.107.** Un premier APK analysé plus tôt avait le SHA-256 `d95faf90…` et 2 pins TLS. Celui-ci a été recompilé à 17:21 et contient 4 pins. Vérifiez le SHA-256 avant de comparer ou de publier.

## 1. Synthèse

![Score et informations](captures/01-synthese-et-score.png)

| Section | High | Warning | Info | Secure |
|---|---|---|---|---|
| Sécurité réseau | 0 | 0 | 1 | 2 |
| Certificat | 0 | 0 | 1 | – |
| Manifeste | 0 | 2 | 0 (compteur MobSF) | – |
| Code | **1** | 3 | 2 | 2 |

- Traqueurs : **0/432**. Secrets codés en dur trouvés : **0**.
- Composants exportés : 0 service, 0 provider, 1 récepteur (AndroidX). MobSF affiche 0 activité exportée car il ne compte pas l'écran de lancement.

Le score reste à 77, comme pour le premier APK 1.0.107 : les corrections apportées ne portent pas sur des points que MobSF note.

## 2. Alertes du code

![Analyse du code](captures/07-analyse-du-code.png)

Le code est obscurci par R8. Les vrais noms viennent du fichier `mapping.txt` de cette compilation.

| Alerte | Gravité | Origine réelle | Verdict |
|---|---|---|---|
| Chiffrement CBC, « padding oracle » | **high** | `v2/e.java` : `createFakeCryptoObject()` d'AndroidX Biometric | **Faux positif.** Objet factice pour la fenêtre biométrique ; aucune donnée de l'application n'est chiffrée ainsi. |
| Peut demander le root | warning | `E2/g.java` : `DeviceIntegrityRules` | **Attendu.** C'est la détection du root de l'application, qui cherche les fichiers `su`. |
| Informations sensibles codées en dur | warning | Compose, kotlinx.serialization et `TransferUiState.Executing` | **Faux positif.** MobSF réagit à des noms contenant « key » ; côté application, il s'agit de la clé d'idempotence d'un virement, générée à chaque fois. |
| Générateur aléatoire non sûr | warning | `kotlin.random` et bibliothèques AndroidX | **Faux positif.** Les clés d'idempotence utilisent `UUID.randomUUID()`, qui est sûr. |
| Écrit des journaux | info | Bibliothèques | **Accepté.** Aucun appel `Log` dans le code source de l'application ; le journal réseau est coupé en release. |
| Copie dans le presse-papiers | info | `C0/C0107h.java` : `AndroidClipboardManager` de Compose | **Accepté.** Capacité de la bibliothèque. La copie du secret 2FA, possible dans le premier APK, a été retirée. |
| Épinglage de certificat | secure | OkHttp et configuration réseau | **Bon point.** Voir la section 3. |
| Détection du root | secure | `E2/g.java` | **Bon point.** |

## 3. Sécurité réseau

![Sécurité réseau](captures/04-securite-reseau.png)

- Le trafic non chiffré est interdit partout.
- **4 pins** sont présents : ISRG Root X1, ISRG Root X2, Root YR et Root YE. Les deux derniers évitent un blocage de l'application lorsque les téléphones feront confiance directement aux nouvelles racines de Let's Encrypt.
- Les pins expirent le **27/12/2027**. Après cette date, Android continue de vérifier le certificat mais ignore l'épinglage : il faut repousser la date dans une version publiée avant.

## 4. Manifeste

![Manifeste](captures/06-manifeste.png)

| Alerte | Verdict |
|---|---|
| Installable sur Android 8.0 (`minSdk` 26) | **Décision à prendre.** Android 8 et 9 ne reçoivent plus de correctifs. Passer à 29 les exclurait. |
| `ProfileInstallReceiver` exporté | **Accepté.** Composant AndroidX protégé par `DUMP`, permission qu'une application ordinaire ne peut pas obtenir. |

Les composants déclarés :

![Composants](captures/14-composants.png)

## 5. Permissions

![Permissions](captures/03-permissions.png)

- `REQUEST_INSTALL_PACKAGES` est la seule jugée dangereuse. Elle sert à la mise à jour intégrée, qui vérifie l'empreinte, le package, le certificat et le numéro de version avant l'installation.
- `INTERNET`, `USE_BIOMETRIC` et `USE_FINGERPRINT` sont normales pour cette application.
- `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` est une protection interne ajoutée par AndroidX.

MobSF compte 2 permissions sur 25 parmi les plus utilisées par des malwares. Cela ne signifie pas que l'application en est un :

![Permissions abusées](captures/10-permissions-abusees.png)

## 6. Signature

![Certificat](captures/02-certificat-de-signature.png)

APK signé en v2 et v3 avec le certificat `CN=Tadbir` (RSA 4096 bits), valable jusqu'en 2054. C'est le même certificat que pour le premier APK 1.0.107.

![Analyse du certificat](captures/05-analyse-du-certificat.png)

## 7. Comportement et APKiD

![Comportement](captures/09-comportement.png)

- **Localisation** : code du mode nuit automatique d'AndroidX AppCompat. L'application ne demande aucune permission de localisation, elle ne peut donc pas lire la position.
- **Sockets et proxy** : fonctionnement normal d'OkHttp.

![APKiD](captures/08-apkid.png)

- **Anti-VM** : correspond à la détection d'émulateur de l'application.
- **Resources Confusion** : APKiD soupçonne une modification des ressources. L'explication probable est leur réduction par R8 (`isShrinkResources`), mais cela n'a pas été vérifié séparément.

## 8. Domaines, URL, traqueurs et secrets

![Domaines](captures/11-domaines.png)
![URL](captures/12-urls.png)
![Traqueurs et secrets](captures/13-traqueurs-et-secrets.png)

Aucun domaine n'est signalé comme malveillant. Seul `tadbir-bank.duckdns.org` appartient à l'application ; les autres adresses viennent des bibliothèques.

## 9. Bibliothèques natives

![Bibliothèques natives](captures/15-bibliotheques-natives-extrait.png)

Extrait du tableau. La seule bibliothèque native est `libandroidx.graphics.path.so`, fournie par AndroidX. NX, canary et RELRO complet sont actifs. L'absence de `FORTIFY` est **acceptée** : la bibliothèque est précompilée.

## 10. Ce que cette analyse ne prouve pas

MobSF n'a pas lancé l'application. Restent à tester sur un téléphone : l'épinglage réel, la biométrie, le verrouillage automatique et l'absence de copie du secret 2FA. La sécurité de l'API se teste séparément. La méthode est dans [`PENTEST-MOBILE.md`](../../docs/securite/PENTEST-MOBILE.md).

## 11. Actions recommandées

1. **Publier avec un nouveau numéro (108 ou plus).** Le module de mise à jour refuse un numéro identique : un téléphone ayant déjà le premier APK 1.0.107 ne recevrait pas les corrections.
2. **Faire vérifier la confirmation des virements par le serveur.** Aujourd'hui, la biométrie est contrôlée seulement par le téléphone ; un jeton volé suffit pour appeler l'API de virement.
3. **Décider du `minSdk`** : garder 26 ou passer à 29.
4. **Repousser l'expiration des pins** avant le 27/12/2027.
