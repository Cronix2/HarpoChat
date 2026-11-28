# Chiffrement de bout en bout : Olm

**Date :** 2026-11-28. **Décision du porteur du projet :** vodozemac dans le noyau partagé (note N2). **Noyau :** v0.2.0 (`OlmAccount`, `OlmSession`, doc serveur `core-integration.md` §9).

## Objectif

Chaque conversation passe par une session Olm à double cliquet. Un téléphone compromis aujourd'hui ne permet pas de lire les messages d'hier qu'un nœud aurait enregistrés : c'est la confidentialité persistante. Il ne permet pas non plus de lire durablement les suivants, puisque le cliquet se renouvelle à chaque réponse.

## Appairage v2 (`e2e/Pairing.kt`)

Le déroulé de la note N2 ne change pas : invitation, demande, code de contrôle, acceptation. Seul le contenu des messages s'enrichit.

| Message | Contenu |
|---|---|
| Demande de B | clé X25519 éphémère, aléa kB, **clé d'identité Olm**, **une clé Olm à usage unique**, nom |
| Acceptation de A | clé X25519 éphémère, **clé d'identité Olm**, **premier message Olm (pré-clé)**, nom |

1. A ouvre la session sortante avec les deux clés de B, puis chiffre un message d'accueil fixe. Ce message part dans l'acceptation.
2. B crée la session entrante à partir de ce message. Sa clé à usage unique est consommée. Chacun a sa session dès la fin de l'appairage, et une seule par contact.

**Liaison des clés à l'échange :**
- Le code de contrôle couvre toute la demande de B, clés Olm comprises. Une demande réécrite par quelqu'un qui connaît S donne un autre code.
- Les deux clés d'identité Olm entrent dans la racine, avec le secret X25519. Si une clé est substituée dans l'acceptation, les deux côtés obtiennent des boîtes différentes. L'appairage échoue au lieu de laisser passer un intermédiaire, et ce dernier, faute du secret X25519, ne peut pas lire les boîtes.

## Messages (`e2e/AppMessage.kt`, `messaging/PostOffice.kt`)

```text
blob = AES-256-GCM(clé du sens, bourrage(type Olm (1 o) ‖ message Olm), aad "calc-msg-v2")
message Olm = Olm(texte ou accusé, codé comme avant)
```

- **Enveloppe** : Olm assure le secret. L'enveloppe garde deux propriétés :
  - le nœud ne voit que l'une des quatre tailles fixes ;
  - il ne voit pas la clé d'identité qu'un message pré-clé porte en clair. Sinon, cette clé relierait entre elles toutes les conversations d'un même appareil.
- **Tailles** : surcoût d'Olm compté à 180 o au pire (154 o pour un pré-clé, 16 o de bourrage CBC, une marge pour les compteurs). Un message porte jusqu'à 1 159 o de texte. Un blob de texte maximal fait 1 400 o, même après 300 messages pré-clés (test sur appareil).
- **Réception** :
  1. ouverture de l'enveloppe ;
  2. `decrypt` sur la session du contact ;
  3. si le message est un pré-clé que la session ne reconnaît pas, `createInboundSession`, comme le recommande la doc du noyau.
- **Rejeu** : Olm refuse un message déjà déchiffré. Un registre des empreintes de blobs traités (table `seen_blobs`, 8 jours) évite qu'un blob traité, mais dont l'ACK s'est perdu, revienne sans fin. Un blob rejoué, falsifié ou illisible est acquitté puis oublié.
- **Contacts appairés avant Olm** : ils gardent l'ancien chiffrement (`PairCipher`, aad « calc-msg-v1 »). Un contact Olm n'accepte jamais l'ancien format.

## Stockage (`messaging/Ratchets.kt`, base v4)

- Le compte Olm (table `olm_account`) et une session par contact (colonne `peers.olmSession`) sont sérialisés par le noyau.
  - La clé de sérialisation vaut HKDF(clé de la base, « calc-olm-v1 », « pickle »).
  - Elle est effacée au verrouillage, comme la clé de la base.
- Chaque opération est suivie de l'écriture de l'état, dans la même transaction que ce qui en dépend : message inséré, accusé ou message mis en file d'envoi.
  - Si la transaction échoue, l'état en mémoire est jeté et relu depuis la base.
  - Le blob n'est pas acquitté et reviendra à la relève suivante.
- Les opérations Olm sont sérialisées par un verrou.
- La boîte de dépôt de l'étape N3 ne change pas. Elle range les blobs tels quels, et ils passent par Olm au déverrouillage.
- **Migration 3 vers 4** :
  - les contacts existants sont conservés, avec l'ancien chiffrement ;
  - les demandes en attente, au format v1, sont retirées : l'invitation est à refaire.

## Vérification

- **Tests JVM** (64 au total) :
  - appairage v2 complet ;
  - substitution d'une clé d'identité qui donne d'autres boîtes ;
  - code de contrôle qui change avec les clés Olm ;
  - enveloppe (sens, falsification, séparation d'avec l'ancien format) ;
  - texte maximal dans 1 400 o.
- **Tests sur appareil** (`OlmOnDeviceTest`, 6 tests, vrai noyau) :
  - conversation dans les deux sens, passage du pré-clé au message normal ;
  - 300 messages pré-clés de taille maximale, tous de 1 400 o ;
  - rejeu refusé ;
  - désordre accepté ;
  - sérialisation (mauvaise clé refusée) ;
  - pré-clé d'une autre identité refusé.
- **Essai réel** sur émulateur, avec deux apps (debug A neuve, release B mise à jour depuis la base v3), à travers `harpo.cronix.fr` :
  1. B, migrée, garde son ancien contact.
  2. Invitation à distance, code de contrôle identique des deux côtés (753 614), acceptation.
  3. Message de A reçu par B, réponse de B reçue par A, accusés « remis » dans les deux sens.
  4. A verrouillée, réception en arrière-plan : PUSH reçu 1,7 s après l'envoi de B, notification neutre. Au déverrouillage, le blob du dépôt passe par Olm et s'affiche.
