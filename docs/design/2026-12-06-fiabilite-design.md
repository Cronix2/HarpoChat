# Fiabilité : dépendances, build reproductible, journal des incidents, masques noirs, débit

**Date :** 2026-12-06.

**Décisions du porteur du projet** (2026-12-06), après une évaluation de l'app critère par critère :
- retirer les dépendances inutiles ;
- un build reproductible, lancé à la main seulement ;
- un journal des incidents local, dans la base chiffrée, consultable dans Réglages ;
- masques des photos et des vidéos en noir uni, au lieu du bruit ;
- débit de couverture app verrouillée porté de 0,1 à 0,5 paquet/s ;
- code de sécurité : un contact ajouté en personne est vérifié d'office, le bouton ne reste que pour les contacts invités à distance ;
- gardés tels quels : LiteRT (aucun gain réel à le remplacer), JNA (gain de quelques microsecondes par appel), `PostOffice` d'un seul tenant (aucune utilité pratique à le découper).

**Serveur** : feu vert de l'équipe serveur pour 0,5 paquet/s, rien à changer de son côté (voir plus bas). Aucun format ne change.

## Dépendances

- **Retirées de l'APK** :
  - `material-icons-extended` : les icônes de l'app sont des tracés maison (`LineIcons`) ;
  - `ui-tooling-preview` et `ui-tooling` : aucun aperçu Compose.
- **Catalogue de versions** : seules restent les entrées utilisées. Retirées :
  - ML Kit (`barcode-scanning`), `signal-protocol-java`, `zxing-android-embedded` ;
  - `security-crypto`, `material`, l'ancien SQLCipher (`android-database-sqlcipher`) ;
  - des doublons de versions AndroidX.
- Aucune bibliothèque Google Play, Firebase ou de télémétrie, comme avant.

## Build reproductible

- Workflow `Build reproductible` (`.github/workflows/reproducible.yml`) : **lancé à la main seulement**, depuis l'onglet Actions, avec la version à vérifier (par exemple `1.0.25`). Il ne tourne ni sur les PR ni à la fusion.
- Il recompile sans clé le code du tag `v<version>`, avec le même JDK (Temurin 17) et les mêmes numéros de version que la release (`VERSION_CODE` = dernier nombre de la version).
- **Comparaison** avec l'APK publié, pour l'APK universel et pour l'APK arm64 : `apksigcopier compare`, l'outil de F-Droid. La signature de l'APK publié, recopiée sur l'APK recompilé, doit donner un fichier identique octet pour octet.
- En cas d'écart, la liste des fichiers qui diffèrent apparaît dans le résumé de l'exécution et dans `differences.txt`.
- Le workflow n'apparaît dans l'onglet Actions qu'une fois fusionné dans `main` : il n'a pas encore tourné.

## Journal des incidents

- **But** : comprendre un souci sans télémétrie. Les erreurs rattrapées en silence (réception, envoi, médias, lien réseau, actions, tâches de session) sont notées, rien ne part sur le réseau.
- **Contenu** : l'heure, le lieu (« lien réseau », « média envoyé »…), le type d'erreur et son message.
  - Jamais de contenu de message.
  - Le message est raccourci à 120 caractères ; une suite hexadécimale de 16 caractères ou plus, ou une suite de type base64 de 32 ou plus, est remplacée par « … » (clés, identifiants).
  - Les 50 dernières lignes ; une erreur identique à la précédente augmente son compteur (« ×3 ») au lieu d'ajouter une ligne.
- **Stockage** : dans la base chiffrée (table `kv`), effacé avec tout le reste.
  - App verrouillée, la base est fermée et un fichier en clair trahirait l'espace privé : les incidents attendent en mémoire, puis la session du vrai code les range à son ouverture. Un redémarrage du téléphone les perd.
  - L'espace factice ne s'y branche jamais : il ne reçoit rien de l'appareil, et ses réglages n'ont pas de journal.
- **Réglages**, groupe « Diagnostic », ligne « Journal des incidents » : la liste, du plus récent au plus ancien.
  - « Copier » met le journal dans le presse-papiers, marqué sensible, avec la version de l'app et celle du noyau.
  - « Vider » l'efface.

## Masques noirs

- Photos et vidéos : chaque pixel couvert devient noir opaque (en vidéo, luminance 16 et chrominance neutre, le noir de la plage vidéo). Le bruit de couleurs aléatoires disparaît.
- Rien ne dépend des pixels d'origine, comme avant ; le bord reste net. L'éditeur de photo montre les masques en noir.

## Débit de couverture app verrouillée

- **0,5 paquet/s dans chaque sens** au lieu de 0,1 : les apps verrouillées tournent au rythme des apps ouvertes en envoi. Un message arrive en 2 s environ au lieu de 10 s, pour environ 3,6 Mo/h au lieu de 0,7.
- **Avis de l'équipe serveur** :
  - le serveur ne distingue pas une app verrouillée d'une app ouverte ;
  - limite d'un téléphone : 50 trames/s ;
  - un lien du Pi sature vers 30 à 60 téléphones actifs à la fois ; au-delà, rien n'est rejeté, la latence augmente ;
  - garder « aucun loop » app verrouillée : leurs retours occuperaient la moitié du lien descendant et un PUSH attendrait environ 4 s au lieu de 2.

## Code de sécurité

- Un contact ajouté en personne (QR et code de contrôle comparé à voix haute) était déjà marqué vérifié à l'ajout, des deux côtés.
- Le bouton de la fiche du contact n'apparaît plus que pour un contact non vérifié, c'est-à-dire invité à distance : « Vérifier en personne ».
- La ligne en tête d'une conversation non vérifiée devient « Contact ajouté à distance : vérifiez-le en personne. »

## Vérification

- **JVM** :
  - `IncidentLogTest` : détail court, masquage des suites hexadécimales, regroupement, plafond de 50, encodage, rapport, attente en mémoire app verrouillée ;
  - `MaskBakerTest` et `YuvFrameTest` : masques noirs ;
  - `NetLogicTest` : 0,5 paquet/s app verrouillée, aucun loop.
  - Suite complète : 306 tests réussis.
