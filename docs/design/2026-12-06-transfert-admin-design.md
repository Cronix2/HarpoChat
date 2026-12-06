# Transfert du rôle d'administrateur, et finitions des groupes

**Date :** 2026-12-06.

**Décision du porteur du projet** (2026-12-05) : faire le transfert du rôle d'administrateur, sans la diffusion.

**Ne touche pas le serveur** : tout passe par des messages chiffrés de bout en bout, conversations privées et boîte du groupe.

## Contrainte

- Les générations (secret du groupe, liste des membres) partent par la conversation privée entre l'administrateur et chaque membre. Le nouvel administrateur doit donc être contact de chaque membre actif.
- Lui seul le sait : la reconnaissance des contacts (`group_members.contactThreadId`) est propre à chaque téléphone.

## Protocole

1. **Offre** : l'administrateur choisit un membre qui est son contact, puis « Transférer le rôle d'administrateur », avec une confirmation dans la page. `GroupTransferOffer` (type 15) part par leur conversation privée.
2. **Réponse** : le membre voit l'offre dans la fiche du groupe, et un bandeau dans la conversation.
   - Il ne peut accepter que s'il connaît tous les autres membres actifs.
   - `GroupTransferAnswer` (type 16) porte l'acceptation, ou le motif du refus : refusé, ou ne connaît pas tous les membres.
3. **Cession** : sur acceptation, l'administrateur redevient simple membre. Il publie dans la boîte du groupe une sorte `TRANSFER = 5` : `rang sortant ‖ nouveau rang ‖ signature Ed25519`, avec sa clé de groupe, liée à la génération (même modèle que `LEAVE`).
4. **Application** : chaque membre vérifie que la signature vient du rang administrateur actuel, puis suit le nouvel administrateur.
   - Rang de l'administrateur, et sa conversation privée avec lui.
   - Le nouvel administrateur crée aussitôt une génération et l'envoie à tous.
5. **Course** : la génération du nouvel administrateur peut arriver chez un membre avant le transfert signé. Elle est mise de côté en mémoire, puis appliquée quand le transfert arrive.

## Rang de l'administrateur

- Le code supposait l'administrateur au rang 0. Son rang est désormais stocké (`groups.adminRank`, base v10) et porté par chaque génération : un octet ajouté à `GroupGen`, obligatoire.
- Un ancien administrateur peut quitter le groupe comme un autre membre, et être retiré par le nouvel administrateur.
- Les invitations envoyées par l'ancien administrateur deviennent caduques : à l'acceptation, l'invité reçoit « groupe complet, à réinviter ».

## Finitions des groupes

- **Erreurs visibles** : une action de groupe qui échoue affiche « L'action n'a pas abouti… » dans la page, au lieu de faire planter l'app. La portée de session ignore désormais une erreur non rattrapée (journalisée).
- **Groupe plein** : une acceptation arrivée quand le groupe était plein reçoit `GroupFull` (type 14). L'invité voit « Ce groupe était complet : l'administrateur peut vous réinviter » au lieu de rester en attente pour toujours.

## Hors périmètre

- **Diffusion** (un expéditeur, des destinataires qui ne se voient pas) : reportée.
- **Transfert vers un membre qui ne connaît pas tout le monde** : impossible par construction. L'offre est alors refusée, avec son motif.

## Vérification

- **JVM** :
  - `GroupEnvelopeTest` : transfert signé, falsifié, rejoué dans une autre génération ;
  - `GroupMessageTest` : offre, réponse, rang dans une génération, taille pour 30 membres ;
  - `GroupOfficeTest` : transfert complet, génération en avance, refus faute de contacts, refus du membre, offre seulement à un contact, transfert signé par un autre refusé, invitations caduques, groupe plein.
- **Sur appareil** :
  - `GroupMailOnDeviceTest` : publication et lecture du transfert, départ d'un ancien administrateur ;
  - `Migration910Test`.
