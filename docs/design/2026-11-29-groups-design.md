# Groupes à pseudonymes

**Date :** 2026-11-29. **Décisions du porteur du projet :** groupe = conversation à part où tout le monde parle à tout le monde ; membres inconnus affichés sous un nom généré ; contacts reconnus sous le nom qu'on leur a donné ; mentions rendues par chaque téléphone ; un administrateur unique. **Dépend de :** noyau et serveur, écarts E25 et E26 (voir « Dépendances »).

## Objectif

Permettre à un petit groupe (30 personnes au plus) de discuter sans que les membres apprennent qui sont les autres, sauf ceux qu'ils connaissent déjà.

- Chacun voit combien de membres compte le groupe.
- Un membre que je n'ai pas dans mes contacts apparaît sous un nom généré, à la manière de Docker : « Loutre placide », « Hibou ponctuel ». Ce nom est le même chez tous ceux qui ne le connaissent pas, et unique dans le groupe.
- Un membre qui est mon contact apparaît sous le nom que je lui ai donné, par exemple « Pascal ». Un autre membre qui le connaît le voit sous son propre nom pour lui.
- Je peux renommer un membre pour moi seul. Ce surnom n'existe que sur mon téléphone.
- **Mentions** : le message désigne un membre, jamais un nom. Chaque téléphone affiche son propre nom pour ce membre : `@Pascal` chez moi, `@Loutre placide` chez quelqu'un qui ne le connaît pas.

## Ce qui ne doit jamais arriver

- Le serveur apprend qu'un groupe existe, qui en fait partie, ou relie deux membres (principe P6).
- Un membre apprend l'identité d'un autre membre qu'il ne connaît pas déjà.
- Un tiers relie le même membre d'un groupe à l'autre, ou apprend que deux membres se connaissent.
- Un membre écrit au nom d'un autre.
- Un membre exclu lit les messages envoyés après son exclusion.

## Hors périmètre

- Historique pour un nouvel arrivant : il voit les messages à partir de son entrée.
- Plusieurs administrateurs, invitation par un membre ordinaire.
- Accusés de réception dans un groupe (voir « Choix laissés au développeur »).
- Médias dans un groupe : ils viendront avec la note sur les pièces jointes.
- La Diffusion (pivot sans échanges entre membres) : reportée.

## Approches considérées

| Approche | Coût d'un message | Pourquoi |
|---|---|---|
| Une copie par membre, sur des sessions Olm de membre à membre | N−1 dépôts, soit environ 40 s pour 10 membres au débit montant constant de 0,5 paquet/s, deux répliques par dépôt | Écartée : trop lente, et elle ralentit toutes les conversations à deux pendant ce temps |
| Relais par le téléphone de l'administrateur | 1 dépôt, puis N−1 par l'administrateur | Écartée : le groupe s'arrête quand ce téléphone est éteint |
| **Boîte partagée et Megolm** | **1 dépôt**, quelle que soit la taille | **Retenue** : rapide, et le serveur ne voit qu'une boîte dont plusieurs clients ont la clé |

Le choix de l'approche a été laissé au développeur par le porteur du projet.

## Rôles

- **L'administrateur** est le créateur. Il est seul à :
  - inviter, parmi ses contacts ;
  - exclure ;
  - renommer le groupe ;
  - régler la durée de vie des messages ;
  - dissoudre le groupe.
- **Un invité** est toujours un contact de l'administrateur. Il accepte ou refuse explicitement.
- **Tout membre** peut partir quand il veut.
- L'administrateur ne peut pas partir sans dissoudre le groupe (choix du développeur : pas de transfert de rôle dans cette version).
- **Confiance** : l'administrateur garantit la liste des membres. Il connaît la vraie identité de chacun, puisque ce sont ses contacts. C'est la contrepartie du modèle à administrateur unique.

## Identités dans un groupe

Pour chaque groupe, chaque membre crée une **clé de signature propre à ce groupe** (Ed25519, graine aléatoire de 32 o, signature par Bouncy Castle comme `Crypto.ed25519Public`). Elle n'a aucun lien avec sa clé d'identité de contact, donc elle ne permet pas de le reconnaître d'un groupe à l'autre.

Chaque membre a un **rang** : son ordre d'entrée (0 pour l'administrateur), jamais réattribué. Le rang sert d'identifiant court dans les messages et les mentions.

**Nom généré** :

- Il est tiré de `SHA-256(identifiant du groupe ‖ clé de signature)`, qui choisit un nom d'animal et un adjectif accordé (listes en français, environ 100 × 100).
- En cas de doublon dans le groupe, le membre de rang le plus élevé prend la combinaison suivante.
- Tous les téléphones calculent donc le même nom.

## Secrets et générations

Un groupe a un **identifiant secret** (16 o aléatoires, stable) et une suite de **générations**.

- Une génération est un secret `G` de 32 o tiré par l'administrateur. De `G` dérivent (HKDF) :
  - la boîte partagée de cette génération (secret de boîte, d'où les clés d'écriture et de lecture par époque, comme pour un contact) ;
  - la clé d'enveloppe des blobs du groupe.
- **Toute modification de la liste crée une nouvelle génération**, donc une nouvelle boîte et de nouvelles sessions Megolm :
  - une entrée : le nouvel arrivant ne lit pas les blobs encore stockés ;
  - une exclusion ou un départ : le partant ne lit pas la suite.
- L'administrateur envoie la nouvelle génération à chaque membre par leur session Olm de contact (message `GroupGen`), avec :
  - l'identifiant du groupe, son nom et le numéro de génération ;
  - `G` ;
  - la liste des membres (rang et clé de signature, 33 o chacun : 30 membres tiennent dans un message) ;
  - la durée de vie des messages.
- **Coût** : 2 dépôts par membre (deux répliques), soit environ 2 minutes pour 30 membres. C'est acceptable, car les changements de liste sont rares.
- **Transition** : un membre surveille l'ancienne boîte encore 24 h après être passé à la nouvelle (choix du développeur), pour les messages partis juste avant le changement.

## Entrée dans le groupe

1. L'administrateur choisit des contacts. L'app envoie à chacun `GroupInvite` (identifiant du groupe, nom, nombre de membres) par la session Olm du contact.
2. L'invité voit « Invitation au groupe *Nom* de *Pascal* », puis accepte ou refuse.
3. S'il accepte, il crée sa clé de signature pour le groupe et répond `GroupJoin` avec cette clé.
4. L'administrateur l'ajoute à la liste et diffuse une nouvelle génération (voir ci-dessus).
5. À la réception de `GroupGen`, chaque membre :
   - surveille la nouvelle boîte ;
   - ouvre une nouvelle session Megolm sortante ;
   - publie sa clé de session et ses codes de reconnaissance dans la boîte (voir ci-dessous).

## Messages dans la boîte partagée

```text
blob = AES-256-GCM(clé d'enveloppe de G, bourrage(sorte (1 o) ‖ contenu), aad "calc-grp-v1")
```

Les tailles fixes (256, 512, 1 024, 1 400 o) restent celles des contacts.

| Sorte | Contenu | Authentification |
|---|---|---|
| `SESSION` | rang, clé de session Megolm exportée | signée par la clé de signature du membre |
| `RECOG` | rang, 64 codes de reconnaissance de 8 o | signée |
| `MSG` | message Megolm, qui contient un `GroupText` | signé par la session Megolm, elle-même liée au rang par `SESSION` |
| `LEAVE` | rang | signée |

- **`GroupText`** : identifiant, date, durée de vie, texte, et liste des mentions. Une mention est un marqueur dans le texte qui renvoie à un rang.
- **Réception** :
  1. ouverture de l'enveloppe ;
  2. vérification de la signature avec la clé du rang dans la liste reçue de l'administrateur ;
  3. pour `MSG`, déchiffrement Megolm avec la session entrante du membre, puis affichage.
- Un blob dont l'auteur n'est pas dans la liste est ignoré.
- **Rotation Megolm** : chaque membre ouvre une nouvelle session sortante à chaque génération, tous les 100 messages et au moins une fois par semaine (choix du développeur). Il publie alors une nouvelle `SESSION`.
- **Jamais d'ACK sur une boîte de groupe.** Un seul ACK, de n'importe quel membre, supprimerait le blob pour tous. Les blobs expirent avec le TTL (7 jours). Les doublons sont écartés par le registre `seen_blobs`.
- **Quota serveur** : 1 000 blobs / 50 Mo par boîte et par jour. Un groupe de 30 très actif reste en dessous. Un dépôt refusé reste en file et le message affiche « non envoyé ».

## Reconnaissance des contacts

- Chaque membre publie dans `RECOG` un code par contact :
  - `HMAC(HKDF(clé de son sens d'envoi vers ce contact, "calc-recog-v1"), identifiant du groupe)`, tronqué à 8 o ;
  - 64 emplacements, complétés par de l'aléa : le nombre de contacts ne se voit pas ;
  - au-delà de 64 contacts, les plus récemment actifs.
- Pour chacun de mes contacts, je calcule le code que ce contact aurait publié, avec la clé de *mon* sens de réception (identique à son sens d'envoi). Une correspondance m'indique que tel rang est ce contact.
- **Pourquoi une clé par sens** : Pascal et moi publions des codes différents. Un autre membre ne peut donc pas remarquer que deux membres partagent un code, ni en déduire qu'ils se connaissent.
- **Limite**, acceptée par le porteur du projet : qui saisit mon téléphone apprend que Pascal est dans ce groupe. Il connaissait déjà Pascal par mes contacts, et il ne voit les autres membres que sous leur nom généré.

## Départ, exclusion, dissolution

- **Départ** : le membre publie `LEAVE` dans la boîte, puis supprime le groupe chez lui. Les autres l'affichent comme parti. L'administrateur crée une nouvelle génération sans lui dès qu'il est en ligne.
- **Exclusion** : l'administrateur crée une nouvelle génération sans le membre, et lui envoie `GroupRemoved` par leur session de contact. Le membre exclu voit « Vous avez été retiré du groupe ».
- **Dissolution** : `GroupDissolved` à chaque membre, qui arrête de surveiller la boîte. Le fil reste lisible en local jusqu'à ce que l'utilisateur l'efface.

## Interface

- **Liste des conversations** : le groupe apparaît comme une conversation, avec son nom, le nombre de membres et l'auteur du dernier message (« Loutre placide : … »).
- **Fil** : chaque message porte le nom de son auteur tel que je le vois. Taper `@` propose la liste des membres, et le marqueur est inséré dans le texte.
- **Fiche du groupe** :
  - nombre de membres et liste des noms tels que je les vois, avec la mention « contact » pour ceux que je connais ;
  - renommer un membre pour moi seul ;
  - durée de vie des messages ;
  - pour l'administrateur : inviter, exclure, renommer le groupe, dissoudre ;
  - pour un membre : quitter.
- **Invitation reçue** : carte dans le fil du contact administrateur, avec « Rejoindre » et « Refuser ».
- **Même style « Silence »** que le reste, icônes vectorielles uniquement.

## Stockage (base v5)

- **`threads`** : une colonne `kind` (contact ou groupe).
- **Nouvelles tables** :
  - `groups` : identifiant, rôle, génération et `G` courants et précédents, mon rang, compte de signature et session Megolm sortante sérialisés, durée de vie ;
  - `group_members` : groupe, rang, clé de signature, contact reconnu, surnom local, parti ;
  - `group_sessions` : sessions Megolm entrantes sérialisées, par groupe, rang et identifiant de session.
- Les messages de groupe vont dans `messages`, avec le rang de l'auteur dans `sender`.
- Mêmes règles que pour Olm :
  - états sérialisés chiffrés avec la clé de sérialisation (HKDF de la clé de la base) ;
  - écrits dans la même transaction que ce qui en dépend ;
  - opérations sérialisées par le verrou de `Ratchets`.

## Réseau (`net/Mailboxes.kt`)

- Une surveillance (`Watch`) gagne deux propriétés pour une boîte de groupe :
  - « partagée » : pas d'ACK ;
  - un jeton d'abonné aléatoire de 16 o, stable par boîte, pour E25.
- La relève demande les blobs après le dernier lu (E26), au lieu de toute l'époque.
- **Arrière-plan** : la boîte de dépôt de l'étape N3 range aussi les blobs de groupe, et ils passent par Megolm au déverrouillage.

## Dépendances (serveur et noyau, un seul lot)

| Écart | Côté | Contenu |
|---|---|---|
| E25 | serveur | SUBSCRIBE porte un jeton d'abonné ; une réserve de SURB par (boîte, jeton) ; un PUT pousse vers chaque jeton. Bornes : ≥ 30 jetons par boîte, environ 4 SURB par jeton |
| E26 | serveur et noyau | champ optionnel `after` (identifiant de blob) dans FETCH, couvert par la signature de lecture |
| — | noyau | Megolm (GroupSession, InboundGroupSession, sérialisation, export et import de clé). La signature Ed25519 se fait dans l'app (Bouncy Castle) |

Ce que la réplique apprend avec E25 : le nombre d'abonnés distincts d'une boîte, jamais qui ils sont.

## Découpage

1. **G1, sans le noyau** (fait) :
   - base v5 ;
   - messages de contrôle sur les sessions de contact (`GroupInvite`, `GroupJoin`, `GroupDecline`, `GroupGen`, `GroupRemoved`, `GroupDissolved`) ;
   - noms générés ;
   - fiche du groupe et invitation.
   - **Vérifié** :
     - tests JVM : messages de contrôle, noms générés, et parcours complet sur trois téléphones simulés (entrée, générations, exclusion, dissolution, 30 membres au plus, générations rejouées ou sans moi ignorées) ;
     - essai sur émulateur à travers le mesh harpo : migration v4 vers v5 sans perte, création, invitation, entrée, fiche vue des deux côtés, exclusion.
2. **G2, avec le noyau v0.3.0** (fait) : boîte partagée, Megolm, `SESSION` et `MSG`, envoi et réception, arrière-plan. L'entrée « Nouveau groupe » est disponible en release.
   - **Dérivations** (sel = identifiant du groupe) : boîte `hkdf(G, "calc-grp-box-v1")`, enveloppe `hkdf(G, "calc-grp-env-v1")`. Le jeton d'abonné vaut `hkdf(graine de signature, sel = boîte, "calc-grp-sub-v1")`, 16 o : il est stable pour une boîte et sans lien d'une boîte à l'autre.
   - **Rejeu** : Megolm redéchiffre un message déjà vu. Chaque couple (session, index) traité est noté dans `seen_blobs`. Un message éphémère détruit puis rejoué ne revient donc pas.
   - **Désordre** : un message arrivé avant la clé de son auteur attend en mémoire (200 au plus), puis s'affiche dès la clé reçue.
   - **Taille** : un texte de groupe est limité comme pour un contact, à 1 159 o. Le surcoût Megolm vaut 82 o plus le bourrage, et le blob fait au plus 1 400 o.
   - **Relève** : jamais d'ACK. Un FETCH reprend après le dernier blob lu, par boîte, époque et réplique (E26). Un PUSH arrive à chaque membre grâce à son jeton (E25), l'auteur compris : son écho est ignoré.
   - **Vérifié** :
     - 7 tests sur appareil avec le vrai noyau : conversation à trois, message avant la clé, rejeu, membre retiré ignoré, écho ignoré, rotation après 100 messages, taille maximale ;
     - essai à travers le mesh harpo : échange dans les deux sens, auteurs affichés sous le nom de contact ; app verrouillée, PUSH 5 s après l'envoi, messages affichés au déverrouillage.
3. **G3** (fait) : reconnaissance des contacts, mentions, départ, réglages de l'administrateur.
   - **Annonce** : à chaque génération, chaque membre dépose une fois sa clé de session et ses codes de reconnaissance, sans attendre d'écrire. Un membre silencieux est donc reconnu par ses contacts.
   - **Codes** : `HMAC(HKDF(clé de mon sens d'envoi, "calc-recog-v1"), identifiant du groupe)`, tronqué à 8 o.
     - 64 emplacements mélangés, complétés par de l'aléa.
     - La signature couvre `"calc-grp-recog-v1" ‖ groupe ‖ génération ‖ rang ‖ codes`.
     - Au-delà de 64 contacts, les plus récemment ajoutés sont publiés.
   - **Mentions** : marqueur `U+E000` suivi de `U+E100 + rang` dans le texte.
     - Taper `@` propose les membres, avec leurs noms tels que je les vois.
     - Un « @Nom » tapé qui correspond à un membre devient sa mention.
     - Chaque téléphone affiche son propre nom, « @Vous » pour la personne mentionnée.
   - **Départ** (sorte `LEAVE`, signé) : le membre cesse de surveiller la boîte (état « parti »), les autres le marquent parti, et l'administrateur crée une génération sans lui. Un membre parti peut être réinvité.
   - **Administrateur** : renommer le groupe et changer la durée de vie des messages créent une nouvelle génération.
   - **Liste des conversations** : aperçu « Nom : message », mentions comprises.
   - **Vérifié** :
     - tests JVM : codes et signatures, mentions, départ et réglages dans `GroupOffice` ;
     - 10 tests sur appareil avec le vrai noyau, dont deux contacts qui se reconnaissent alors que le troisième membre ne les reconnaît pas, une annonce par génération et un départ falsifié refusé ;
     - essai à travers le mesh harpo : mention vue « @Contact » chez l'auteur et « @Vous » chez le destinataire, renommage et durée de vie reçus, départ du membre.

## Cas limites

- **Contacts appairés avant Olm** : ils ne peuvent pas être invités. Leur ancien chiffrement n'a pas de confidentialité persistante, et `GroupGen` porte le secret du groupe.
- **Membre longtemps hors ligne** : à la reconnexion, l'app traite les messages de contrôle de ses contacts avant d'envoyer dans un groupe. Un message déposé dans une boîte que les autres ne surveillent plus (plus de 24 h après le changement) serait perdu.
- **Taille de `GroupGen`** : nom du groupe limité à 48 o en UTF-8. Avec 30 membres, le message fait environ 1 100 o, sous la limite de 1 189 o d'un message Olm.
- **Signatures** : elles couvrent l'identifiant du groupe, la génération, la sorte et le contenu. Une signature ne se rejoue donc ni dans un autre groupe ni dans une autre génération.

## Choix laissés au développeur

- Pas d'accusés de réception dans un groupe : un accusé par membre multiplierait les dépôts par N. Un message passe à « envoyé » une fois déposé.
- Listes de noms, accords et format du marqueur de mention.
- Durée de surveillance de l'ancienne boîte après un changement de génération (24 h proposées).
- Ordre d'affichage des messages : la date de l'expéditeur, comme pour les contacts.

## Vérification prévue

- **Tests JVM** :
  - dérivations de `G` ;
  - enveloppe de groupe ;
  - noms générés stables et uniques ;
  - codes de reconnaissance : correspondance entre contacts, aucune correspondance entre les codes publiés par deux contacts ;
  - mentions.
- **Tests sur appareil** avec le vrai noyau : Megolm de bout en bout, rotation, rejet d'un blob signé par un non-membre, exclusion (l'exclu ne lit pas la génération suivante).
- **Essai réel** sur émulateur avec trois apps et le mesh harpo : groupe de 3, un membre contact d'un autre et inconnu du troisième, mentions vues différemment, exclusion, PUSH app verrouillée.
