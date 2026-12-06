# Confort et sécurité : déverrouillage, galerie, images de contact, alertes

**Date :** 2026-12-06.

**Décisions du porteur du projet** (2026-12-06) :
- images de contact tirées de game-icons.net (CC BY 3.0, auteurs cités) ;
- blocage progressif contre le forçage du code, actif par défaut ;
- intégrité visible : « rejets et pertes », sans cadre de signature (les messages sont déjà authentifiés) ;
- alerte d'espionnage, suppression d'un contact actuel, code leurre (soumis à part, voir la fin) ;
- débit plancher en arrière-plan gardé à 0,1 paquet/s.

**Serveur** : aucun format ne change.

## Déverrouillage plus rapide, vibration nette

- **Mesure sur l'émulateur** : 1,05 s entre l'appui long reconnu et l'ouverture, 1,24 s pour la première ouverture qui migre la base.
- **Vérifications en parallèle** : le code secret et le code d'effacement sont étirés (PBKDF2, 210 000 itérations) en même temps, et non plus l'un après l'autre. Le temps reste le même quel que soit le code tapé.
- **Clé brute pour SQLCipher** : la base est ouverte avec sa clé de 32 octets au format `x'…'`, sans second étirement.
  - Une base existante est convertie une fois, au déverrouillage (`changePassword`).
  - Test sur appareil, plus un essai sur l'app release : conversations intactes après la mise à jour.
- **Vibration** :
  - par le vibreur (`VibrationEffect`, permission normale VIBRATE) : 28 ms à la reconnaissance de l'appui long, 45 ms à l'ouverture ;
  - le retour tactile du système est coupé sur les Samsung dont la vibration au toucher est désactivée ;
  - le retour automatique de Compose sur l'appui long interrompait la vibration au bout de 2 à 10 ms : il est désactivé sur la touche « = ».

## Blocage après des essais ratés

- Après 5 codes faux, l'appui long sur « = » est ignoré 1 minute, puis 5, 15 et 60 minutes. La calculatrice continue de calculer normalement.
- Le bon code remet le compteur à zéro. Le code d'effacement n'est jamais bloqué.
- Le compteur est rangé hors de la base, dans des préférences privées : il doit rester lisible app verrouillée.
- Une horloge reculée ne lève pas le blocage.
- Réglage « Bloquer après 5 essais ratés », activé par défaut.

## Galerie des médias

- Photos et vidéos en grille, rangées par mois ; vocaux en liste.
- Ouverte depuis la fiche d'un contact, la fiche d'un groupe, et l'icône « Médias » de la liste des conversations (toutes les conversations, avec le nom sur chaque média).
- Les visionneuses sont celles de l'app. Les vignettes sont décodées en mémoire : rien n'est écrit hors de la base chiffrée.

## Images de contact

- Chaque contact montre le dessin de l'animal de son nom généré, sur un fond d'une des 12 teintes, tirée de sa clé d'identité.
  - L'image ne change pas quand on renomme le contact, et personne ne choisit la sienne.
- Un membre de groupe inconnu montre l'animal de son nom dans le groupe. Un groupe montre un pictogramme, sur une teinte tirée de son identifiant.
- Un ancien contact (avant Olm) garde son initiale : il n'a pas de clé d'identité.
- **Dessins** : 100 tracés de game-icons.net (Lorc, Delapouite, Caro Asercion, Skoll, DarkZaitzev, Cathelineau), repris tels quels dans `app/src/main/assets/animals.txt`.
  - Les 21 animaux sans dessin propre prennent le plus proche : l'hermine pour les mustélidés et le suricate, le héron pour la cigogne, etc.
  - Une patte sert de dessin générique.
  - Les auteurs sont cités dans Réglages, « À propos », et dans le README.

## Intégrité visible

- **Rejet** : un blob de la boîte d'un contact dont l'enveloppe ne s'ouvre pas, ou que la session Olm refuse, n'est jamais affiché.
  - Une ligne système le signale : « Un message reçu a été rejeté : il avait été modifié en chemin ou ne venait pas de votre contact. »
  - Une seule ligne par heure et par conversation : un nœud qui enverrait du bruit en boucle ne peut pas noyer la conversation.
  - Un contenu illisible après un déchiffrement réussi n'est pas signalé : ce peut être un type de message d'une version plus récente de l'app.
- **Perte** : un message privé envoyé mais jamais remis est signalé sous sa bulle :
  - « pas encore remis » après un jour ;
  - « non remis » après 7 jours, la durée de conservation des boîtes.
  - Pas dans les groupes : il n'y a pas d'accusé de réception par destinataire.
- **Avis de l'équipe serveur** :
  - un serveur sain ne réécrit ni ne tronque jamais un blob : un blob altéré sur une boîte de contact vient d'un nœud défaillant ou malveillant ;
  - seules les réponses « en-têtes seulement » (E28) sont tronquées par construction ; elles ne servent qu'à compter les morceaux d'une pièce jointe et ne passent jamais par la réception des boîtes de contact ;
  - la conservation est de 7 jours sur nos nœuds, mais la spécification en fait un maximum : un opérateur peut régler moins, et un message serait alors perdu avant la mention « non remis ».

## Alerte d'espionnage

- **Services d'accessibilité actifs** : ils peuvent lire les messages déchiffrés, et le blocage des captures ne les arrête pas.
  - Un service quelconque déclenche une alerte, avec son nom et un accès aux réglages d'accessibilité.
  - Un outil d'accessibilité déclaré (lecteur d'écran, menu d'accessibilité) déclenche un avis discret, qu'on peut masquer.
- **Superposition** : un appui reçu à travers la fenêtre d'une autre app (`FLAG_WINDOW_IS_OBSCURED`) déclenche une alerte.
- L'alerte s'affiche en tête des conversations, et une ligne apparaît dans le bilan de protection.
- **Essai réel** : le menu d'accessibilité du système donne l'avis discret ; un service de test sans déclaration, livré dans l'APK de test seulement, donne l'alerte.

## Suppression d'un contact actuel

- **Sur ce téléphone seulement** : conversation, messages, pièces jointes, envois en attente, invitations, clés et session Olm sont effacés. Le contact n'est pas prévenu.
- Sa boîte n'est plus surveillée : la liste des boîtes suit la table des contacts.
- **Refusée tant qu'un groupe en dépend**, avec le nom du groupe. Les clés d'un groupe passent par la conversation privée entre l'administrateur et chaque membre :
  - si le contact administre un de mes groupes, il faut d'abord quitter le groupe ;
  - s'il est membre d'un groupe que j'administre, il faut d'abord l'en retirer.

## Fluidité

- La liste des conversations montre des lignes d'attente le temps que la base réponde, au lieu de « Aucune conversation ».
- Une conversation s'ouvre déjà en bas. Seuls les nouveaux messages arrivent en fondu.
- Les feuilles du bas s'ouvrent en entier, d'un seul mouvement.

## Code leurre : en attente

- Il touche la sécurité : stockage, déni plausible, comportement des autres codes. Ses détails sont soumis au porteur du projet avant d'être construits.

## Vérification

- **JVM** : `AttemptGuardTest`, `MediaGalleryTest`, `AnimalArtTest` (chaque animal a son dessin), `IntegrityTest`, `SpyWatchTest`.
- **Sur appareil** : `RawKeyMigrationTest`, `IntegrityOnDeviceTest`, `ContactRemovalTest`, `LegacyContactsTest`. Suite complète : 109 tests réussis.
- **Essais réels** sur l'app release, mise à jour par-dessus ses vraies données :
  - migration de la base ;
  - durée d'ouverture et vibrations, relevées dans le journal du vibreur ;
  - blocage après 5 essais, puis ouverture une minute plus tard ;
  - galerie ;
  - images de contact ;
  - alertes d'espionnage ;
  - refus de supprimer un membre d'un groupe administré.
- **Non essayé en réel** :
  - un blob falsifié sur une vraie boîte ;
  - un appui à travers une superposition ;
  - une suppression complète de contact, couverte par le test sur appareil.
