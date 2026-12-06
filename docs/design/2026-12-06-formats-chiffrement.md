# Formats de chiffrement de l'app, à reprendre dans le noyau

**Date :** 2026-12-06.

**Décision du porteur du projet** (2026-12-06) : le chiffrement restant côté Kotlin passe dans corekit (v0.6.0), par des opérations de haut niveau. Les formats restent identiques octet pour octet : les contacts et groupes existants doivent continuer à fonctionner.

**Vecteurs** : `app/src/test/resources/crypto-vectors.json`, produits et vérifiés par `CryptoVectorsTest`.
- Chaque blob y est recalculé à partir de la description ci-dessous, avec un nonce fixé (`in_nonce`).
- Le code de production doit l'ouvrir.
- Toute dérive d'un format fait échouer le test.

## Primitives

- **HKDF-SHA256** (RFC 5869) : `hkdf(ikm, sel, info, longueur = 32)`, info en UTF-8.
- **AES-256-GCM** : `nonce (12 o) ‖ chiffré ‖ étiquette (16 o)`, nonce aléatoire, données associées (`aad`) authentifiées. Une ouverture ratée rend « rien ».
- **X25519** : refuse un secret partagé entièrement nul.
- **Ed25519** : RFC 8032 pur, sans préhachage ni contexte. Clé privée = graine de 32 octets.
- **HMAC-SHA256** (RFC 2104) ; **SHA-256**.

## Bourrage

- Paliers de blob : 256, 512, 1 024 et 1 400 octets. Le chiffrement ajoute 28 octets.
- `pad(d)` = `longueur de d (2 o, gros-boutiste) ‖ d ‖ zéros`, jusqu'à `palier − 28`, au plus petit palier où `|d| + 2` tient.
- Clair maximal : 1 370 octets. `unpad` refuse une longueur annoncée supérieure à ce qui suit.

## Appairage (spec §9)

- Sel : `"calc-pair-v1"`. `S` : secret de 32 octets de l'invitation ; `kB` : aléa de 32 octets de B.
- **Dérivations** :
  - `invite-id` : `hkdf(S, sel, "invite-id", 16)`, en hexadécimal ;
  - boîte de demande : `hkdf(S, sel, "request-box")` ; clé de demande : `hkdf(S, sel, "request-key")` ;
  - boîte de réponse : `hkdf(S ‖ kB, sel, "response-box")` ; clé de réponse : `hkdf(S ‖ kB, sel, "response-key")`.
- **Demande de B** : `seal(clé de demande, pad(0x02 ‖ ePub_B ‖ kB ‖ identité Olm de B ‖ clé à usage unique de B ‖ nom), aad "calc-pair-request")`.
  - Clés de 32 octets.
  - Nom en UTF-8, coupé à 64 octets sans couper un caractère.
- **Acceptation de A** : `seal(clé de réponse, pad(0x02 ‖ ePub_A ‖ identité Olm de A ‖ longueur du message Olm (2 o) ‖ message Olm pré-clé ‖ nom), aad "calc-pair-accept")`.
- **Code de contrôle** : `h = hkdf(S ‖ ePub_B ‖ kB ‖ identité_B ‖ clé à usage unique_B, sel, "sas-v2", 8)`.
  - Lu comme entier signé de 64 bits gros-boutiste, valeur absolue, modulo 1 000 000.
  - Affiché sur 6 chiffres, « 123 456 ».
- **Secrets permanents** (A = celui qui montre l'invitation) :
  - `secret = x25519(ma clé éphémère, la sienne)` ;
  - `racine = hkdf(secret ‖ ePub_A ‖ ePub_B ‖ identité_A ‖ identité_B, S, "root-v2")` ;
  - boîtes et clés : `hkdf(racine, sel, "a2b-box" | "b2a-box" | "a2b-key" | "b2a-key")` ;
  - fil : `hkdf(racine, sel, "thread", 16)` en hexadécimal.
  - A envoie par `a2b`, reçoit par `b2a` ; B l'inverse.

## Enveloppe d'un contact

- `seal(clé de sens, pad(type Olm (1 o) ‖ corps Olm), aad "calc-msg-v2")`.
- À l'ouverture, refus si le clair débourré fait moins de 2 octets.

## Groupe

- Boîte : `hkdf(secret de génération, id du groupe, "calc-grp-box-v1")`.
- Clé d'enveloppe : `hkdf(secret, id, "calc-grp-env-v1")`.
- Blob : `seal(clé d'enveloppe, pad(sorte (1 o) ‖ contenu), aad "calc-grp-v1")`, sorte de 1 à 255. Refus si le clair est vide.
- **Jeton d'abonné** : `hkdf(graine de signature, boîte, "calc-grp-sub-v1", 16)`.
- **SESSION** :
  - contenu : `rang (1) ‖ longueur (2) ‖ clé de session Megolm ‖ signature (64)` ;
  - données signées : `"calc-grp-sess-v1" ‖ id ‖ génération (4 o, gros-boutiste) ‖ rang ‖ clé`.
- **RECOG** :
  - code d'un contact : `HMAC(hkdf(clé de sens, vide, "calc-recog-v1"), id)`, 8 premiers octets ;
  - contenu : `rang ‖ 64 codes (complétés d'aléa, mélangés) ‖ signature`, signée sur `"calc-grp-recog-v1" ‖ id ‖ génération ‖ rang ‖ codes`.
- **LEAVE** : `rang ‖ signature`, signée sur `"calc-grp-leave-v1" ‖ id ‖ génération ‖ rang`.
- **TRANSFER** : `rang sortant ‖ nouveau rang ‖ signature`, signée sur `"calc-grp-transfer-v1" ‖ id ‖ génération ‖ rang sortant ‖ nouveau rang`.
- **MSG** : `rang ‖ message Megolm`.

## Reste dans l'app

- Coffre (PBKDF2, clé matérielle Android) et clé de la base.
- Code de sécurité (SHA-512 itéré, `SafetyCode`), sauf si le noyau l'expose.
