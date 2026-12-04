# Envoi des photos (lot P2)

**Date :** 2026-12-04.

**Décisions du porteur du projet :**
- **Transport** : morceaux LARGE dans une boîte éphémère, avec un volume visible mais atténué par paliers.
- **Photo reçue** : gardée dans la base chiffrée, effacée avec son message (expiration éphémère comprise) et jamais exportable.
- **Téléchargement** : à la demande, d'un appui.
- **Envoi** : le message qui porte la clé ne part qu'après avoir vérifié que tous les morceaux sont arrivés.

**Dépend de :** noyau v0.4.1 (`attachmentSeal` et `attachmentOpen`, E27), déployé sur les trois nœuds du Pi.

## Objectif

L'éditeur du lot P1 produit un JPEG masqué de 1 Mio au plus. P2 l'envoie à un contact ou à un groupe, et le destinataire le télécharge et l'affiche dans la conversation.

## Ce qui ne doit jamais arriver

- Un nœud voit le contenu, la taille exacte, l'expéditeur ou le destinataire d'une photo. Il peut seulement voir qu'un téléphone envoie ou reçoit des paquets LARGE, et le palier de la photo.
- Le message qui porte la clé part alors qu'un morceau manque : le destinataire aurait une photo impossible à ouvrir.
- Une photo reçue est écrite ailleurs que dans la base chiffrée, survit à l'effacement de son message, ou sort de l'app.
- Un morceau modifié ou remplacé produit une image : `attachmentOpen` le refuse, et la photo reste en échec.

## Format

**Message `AppMessage.Photo` (type 9)**, chiffré de bout en bout comme un texte, par Olm pour un contact et par Megolm pour un groupe.

| Champ | Taille |
|---|---|
| version, type | 1 + 1 o |
| id du message | 16 o |
| date d'envoi | 8 o |
| durée de vie | 4 o |
| `secret` de la boîte éphémère | 32 o |
| époque du dépôt | 4 o |
| clé du média | 32 o |
| palier (0 = 256 Kio, 1 = 1 Mio) | 1 o |
| taille exacte, pour l'affichage | 4 o |
| largeur, hauteur | 2 + 2 o |

- Ce message pèse 107 o.
- **Palier** : une photo utilise le palier de 256 Kio ou de 1 Mio. Un message annonçant le palier de 4 Mio, ou une taille supérieure à son palier, est rejeté. Une ligne de base de données ne dépasse donc jamais 1 Mio, sous la limite de 2 Mo d'Android.
- **Boîte éphémère** : `FfiMailboxKeys.derive(secret, époque)`, avec un `secret` aléatoire par photo. Pour un groupe, un seul dépôt.

## Envoi

1. Dans l'éditeur, « Envoyer » s'active dès la fin de la détection. La photo est gravée (`MaskBaker.render`), puis l'éditeur se ferme et la conversation affiche la photo avec « Envoi… ».
2. **Mise en base**, dans une même transaction :
   - le message, avec le texte « Photo » qui sert à l'aperçu de la liste ;
   - une ligne `attachments`, qui contient le JPEG (pour l'affichage chez l'expéditeur), le secret, l'époque, la clé, le palier, la taille et les dimensions, avec l'état `UPLOADING`.
3. **Dépôt** :
   - `attachmentSeal` découpe la photo en 9 ou 33 morceaux ;
   - chaque morceau part en PUT LARGE vers chaque réplique de la boîte éphémère, toutes avec la même époque ;
   - ces paquets passent par un **flux LARGE séparé** : environ 10 paquets par seconde, seulement pendant un envoi et seulement app ouverte, sans leurres ;
   - le flux SMALL garde son rythme constant.
4. **Vérification** : relève de la boîte, décrite plus bas, jusqu'à retrouver tous les index de morceaux.
   - Les morceaux manquants sont redéposés, au plus deux fois.
   - Au-delà, la photo passe en échec (« Échec de l'envoi, toucher pour réessayer »). Une nouvelle tentative rescelle la photo avec une clé et une boîte neuves.
5. **Message** : la vérification faite, `AppMessage.Photo` part par la file habituelle (outbox persistante). La photo prend alors le statut du message : envoyé, puis remis.

Si l'app se verrouille pendant un dépôt, la photo passe en échec à la session suivante. Le JPEG gardé en base permet de réessayer.

## Réception

- `AppMessage.Photo` reçu : le message et une ligne `attachments` sont créés, à l'état `REMOTE`, sans données. Un accusé de réception part comme pour un texte.
- **Bulle** : un cadre aux proportions de la photo, avec « Photo · 340 Ko » et « Toucher pour télécharger ».
- **Téléchargement** :
  - la relève progresse en « Téléchargement 12/33 » ;
  - quand tous les morceaux sont là, `attachmentOpen` reconstitue le JPEG, enregistré dans la ligne en `READY` ;
  - en cas d'échec : « Échec, toucher pour réessayer ».
- **Affichage** : la photo dans la bulle, et un appui l'ouvre en plein écran. Il n'existe ni bouton d'enregistrement ni de partage, et les captures restent bloquées.

## Relève LARGE

- **Requête** :
  - `buildFetch`, puis `buildFetchAfter`, avec 16 SURB, dans un paquet LARGE, une réplique à la fois ;
  - chaque morceau revient seul dans une réponse LARGE ;
  - pendant une relève, le débit descendant demandé à la passerelle passe à 10 par seconde (`COVER_RATE`), puis revient au réglage normal.
- **Curseur exact** (précision de l'équipe serveur) :
  - la réplique consomme les SURB dans l'ordre de la liste, en suivant l'ordre de dépôt de la boîte, et un morceau prend un SURB à lui seul ;
  - chaque réponse revient sur un SURB de rang connu, même dans le désordre ;
  - le lot suivant reprend après le dernier blob de la réponse de rang le plus élevé : aucun doublon ;
  - une réponse perdue laisse un trou, que la relève comble en repartant du début, sur la même réplique ou la suivante ;
  - mesure : une photo de 9 morceaux part en 10 s, avec une seule relève et exactement 9 réponses.
- **Changement de réplique** : un lot sans morceau nouveau, ou sans réponse en 20 s, fait passer à la réplique suivante.
- **Fin** : la relève s'arrête dès que tous les index sont là, ou après 90 s sans progrès.

## Effacement

- Un message éphémère expiré efface sa ligne `attachments` dans la même tâche : `secure_delete` est déjà actif sur la base.
- Les morceaux restent sur les nœuds jusqu'à leur expiration, 7 jours. Ils sont chiffrés avec une clé qui n'existe que dans les messages.

## Code

| Fichier | Rôle |
|---|---|
| `e2e/AppMessage.kt` | Type `Photo` |
| `data/Entities.kt`, `Dao.kt`, `AppDatabase.kt` | Table `attachments`, base v7 et migration 6 → 7 |
| `net/Mailboxes.kt` | PUT et FETCH LARGE, collecteur par boîte, file LARGE |
| `net/MeshClient.kt` | Flux LARGE séparé, hausse du débit descendant pendant une relève, `LargeTransport` |
| `net/NodeLink.kt` | Trames LARGE |
| `messaging/ChunkCollector.kt` | Suivi des morceaux, complétude, choix du curseur (pur, JVM) |
| `messaging/PhotoPost.kt` | Envoi (sceller, déposer, vérifier, envoyer le message), téléchargement, progression |
| `messaging/PostOffice.kt`, `GroupMail.kt` | `Photo` reçu et envoyé, pour un contact et un groupe |
| `ui/ChatScreen.kt`, `ChatRoute.kt`, `media/PhotoEditorScreen.kt` | Bulle photo, plein écran, bouton « Envoyer » |

## Vérification

- **Tests JVM** :
  - codage et décodage de `Photo`, avec refus du palier de 4 Mio et d'une taille hors palier ;
  - `ChunkCollector` : complétude, doublons, morceaux manquants, curseur ;
  - purge des pièces jointes orphelines.
- **Tests sur appareil** :
  - vecteurs `attachment-v1.json` du noyau ;
  - envoi et réception complets entre deux bases, par un transport factice : contact, groupe, morceau manquant redéposé, morceau modifié refusé.
- **Essai réel**, fait le 2026-12-04 : photo de 339 Ko envoyée entre les deux apps de l'émulateur, à travers le mesh du Pi.
  - **Envoi** : environ 18 s, dont 66 PUT LARGE (33 morceaux × 2 répliques) et une vérification qui retrouve les 33 morceaux en un ou deux lots.
  - **Message** : il part juste après ; l'accusé de réception revient.
  - **Destinataire** : la photo s'ouvre et s'affiche, masques compris.
