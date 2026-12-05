# Vidéos anonymisées

**Date :** 2026-12-05.

**Décision du porteur du projet** : enregistrer, puis anonymiser en deux passes (piste 1), avec ces limites : 30 secondes, 480p, palier de 4 Mio. Tous les visages sont masqués, sans démasquage ni masque à la main.

**Serveur** : aucun format ne change (nouveau type de message chiffré, même transport que les photos). Le palier de 4 Mio (`AttachmentBucket.M4`, déjà dans le noyau v0.4.1) est accepté tel quel par les nœuds en v0.4.1 (réponse de l'équipe serveur, 2026-12-05), sans réglage.

## But

Envoyer une courte vidéo sans révéler qui y figure ni qui parle.

- Les visages sont trouvés et masqués d'office, sur toute la durée.
- La voix est transformée comme pour les messages vocaux.
- Les métadonnées disparaissent (position, appareil, date) : la vidéo est entièrement réencodée.

## Ce qui ne doit jamais arriver

Ces règles reprennent celles des photos et des vocaux.

- La vidéo d'origine, ou une version non masquée, est écrite sur le stockage de l'app, même temporairement. Une vidéo de la galerie reste où elle est : l'app la lit sans la copier.
- La vidéo enregistrée par la caméra de l'app laisse une trace dans la galerie ou dans un fichier.
- Un masque dépend des pixels du visage. Un flou ou une pixellisation laissent passer de l'information sur le visage : ils sont exclus.
- La version d'origine peut être revue : l'aperçu montre seulement la vidéo anonymisée.
- La vidéo envoyée garde la voix d'origine, ou des métadonnées.
- Le traitement continue, ou une vidéo reste en mémoire, après le verrouillage ou le passage en arrière-plan.
- La détection ou le traitement ouvrent une connexion réseau.

## Hors périmètre

- Démasquer un visage, ou masquer à la main une zone : un geste fait sur une image ne suit pas la personne d'une image à l'autre.
- Masquer autre chose que des visages (silhouettes, plaques, textes).
- Couper la vidéo ou choisir un passage.
- Exporter une vidéo reçue.

## Pistes étudiées

1. **Enregistrer, puis anonymiser en deux passes (retenue)** : la vidéo est entière avant le traitement, ce qui permet de prolonger chaque masque avant et après, et de combler les trous entre deux détections. Il faut attendre à peu près la durée de la vidéo.
2. **Masquer en direct pendant l'enregistrement** : pas d'attente, mais un visage raté sur une image y reste gravé, la détection ne suit pas 30 images par seconde sur un téléphone modeste, et la galerie est exclue.
3. **Masquer les silhouettes entières** : plus sûr, mais il faut un nouveau modèle et l'image devient peu lisible.

## Limites

- **Durée** : 30 secondes au plus. Une vidéo plus longue de la galerie est coupée à 30 secondes ; l'écran le signale avant l'envoi.
- **Image** : 480 pixels sur le petit côté, 848 au plus sur le grand, dimensions multiples de 16. Les proportions d'origine sont gardées, sans bandes noires ; la rotation est appliquée aux pixels.
- **Cadence** : 30 images par seconde au plus ; une source plus rapide perd des images.
- **Taille** : 4 Mio au plus (palier M4).
  - Vidéo H.264 visée à 900 kbit/s ; son AAC mono 16 kHz à 24 kbit/s. 30 secondes font environ 3,5 Mo.
  - Si le résultat dépasse 4 Mio (un encodeur dépasse parfois sa cible), la vidéo est réencodée à 70 % du débit, une seule fois ; au-delà, l'envoi est refusé avec un message.

## Sources

Deux entrées, comme pour les photos : la feuille « Joindre » propose « Vidéo » (caméra de l'app) et « Vidéo de la galerie ».

- **Caméra de l'app** :
  - images de CameraX (analyse d'image, 720p en 16:9 au plus), codées en H.264 à haut débit (3 Mbit/s) **en mémoire** ;
  - son par `AudioRecord`, mono 16 kHz, en mémoire ;
  - caméra avant ou arrière, 30 secondes au plus ;
  - permissions caméra et micro demandées au premier usage seulement.
  - Rien n'est écrit : l'enregistrement brut, compressé, tient en environ 12 Mo de mémoire. Il est rangé dans le même MP4 en mémoire que la sortie (voir « Conteneur »), pour que les deux sources suivent ensuite exactement le même traitement.
- **Galerie** : sélecteur du système, sans permission. L'app lit le fichier par son descripteur.

## Traitement

Tout se fait sur le téléphone, avec les codecs intégrés d'Android.

1. **Lecture** : la piste vidéo est décodée image par image (`MediaExtractor`, `MediaCodec`). Chaque image est réduite et tournée vers le format de sortie par le même rééchantillonneur.
2. **Première passe, détection** :
   - environ 10 images par seconde analysées (une sur trois à 30 images par seconde) ;
   - le détecteur YuNet existant, en une passe sur l'image réduite (les tuiles des photos ne servent à rien à 480p) ;
   - un seuil abaissé pour rater moins de visages : mieux vaut un masque de trop qu'un visage visible.
3. **Masques dans le temps** (calcul pur, testé en JVM) :
   - pour chaque image, on prend l'union des visages détectés dans une fenêtre de plus ou moins 0,4 seconde ;
   - chaque boîte est agrandie de 30 % ;
   - un visage reste donc masqué avant sa première détection et après sa dernière, et un trou de détection plus court que 0,8 seconde est comblé ;
   - un visage qui bouge vite laisse un masque étiré plutôt qu'un visage découvert.
4. **Deuxième passe, gravure** : la vidéo est décodée une seconde fois. Chaque image est réduite et tournée, les masques sont gravés, puis elle est codée en H.264.
   - **Masque** : ovale rempli d'un grain de couleurs aléatoires, comme sur les photos. La grille de grain est tirée une fois par vidéo, pour que le masque ne scintille pas ; elle ne dépend jamais des pixels d'origine.
5. **Son** :
   - décodé, réduit en mono, rééchantillonné à 16 kHz, transformé par `VoiceMorph`, puis codé en AAC ;
   - une vidéo sans son reste sans son.
6. **Conteneur** :
   - un fichier MP4 écrit **en mémoire** par un petit écrivain maison ;
   - `MediaMuxer` exige un fichier, d'où ce choix.
   - Seules les pistes vidéo et son y figurent : pas de date, de position ni de nom d'appareil.
7. **Effacement** : les tampons bruts (enregistrement de la caméra, son d'origine) sont mis à zéro dès la fin du traitement, ou à l'abandon.

**Progression** : une barre couvre les deux passes et le son. Quitter l'écran, verrouiller l'app ou la passer en arrière-plan arrête tout et efface tout.

## Aperçu et envoi

- L'aperçu lit la vidéo anonymisée depuis la mémoire (`MediaPlayer` avec une source en mémoire).
- Une ligne rappelle la limite : « Les visages sont masqués et la voix transformée. Le décor, les vêtements et les mots restent visibles ou audibles. »
- Deux boutons : « Envoyer » et « Supprimer ».

## Transport

- **Message `AppMessage.Video` (type 13)** :
  - mêmes champs de transport que la photo (secret, époque, clé, palier, longueur), avec en plus le palier de 4 Mio ;
  - durée en millisecondes ;
  - largeur et hauteur.
  - Un message dont la taille dépasse son palier, ou dont la durée dépasse 30 secondes, est refusé.
- **Morceaux** : identiques aux photos, soit 132 morceaux de 32 Ko au palier M4 (environ 4,2 Mio avec le surcoût).
- **Réseau** (chiffres de l'équipe serveur) :
  - quota par boîte de 1 000 blobs ou 50 Mio, durée de vie de 7 jours par blob : un média M4 passe largement ;
  - le goulot est le lien entre nœuds, à 10 trames par seconde partagées par tout le trafic. Les morceaux d'un média M4 partent donc à **5 par seconde au plus**, pour ne pas faire attendre les messages des autres : environ 55 secondes pour les 264 dépôts (deux répliques) ;
  - vérification d'une réplique et relève par le destinataire : 20 à 25 secondes chacune ;
  - un nœud a 128 Mio de mémoire, soit une trentaine de médias M4 à la fois ; au-delà, un dépôt est perdu sans réponse, et la vérification le renvoie.
- **Reprise** : les morceaux chiffrés sont gardés jusqu'à la fin de la vérification. Une nouvelle fermeture donnerait une autre clé, et les morceaux déjà déposés seraient perdus.
- **Ce qu'un observateur voit** : sur le lien du téléphone, environ 264 paquets LARGE, donc le palier M4 ; entre les nœuds, les trames LARGE n'ont pas de bourrage LARGE, et une rafale de 132 trames peut se suivre jusqu'aux répliques ; la relève du destinataire révèle aussi le palier. L'étalement à 5 par seconde atténue à peine.
- **Stockage** : une ligne de la base Android ne doit pas dépasser 2 Mo.
  - Une nouvelle table range une pièce jointe de plus de 1 Mio en parts de 1 Mio.
  - Les photos et les vocaux ne changent pas.
  - Base v9, avec migration.

## Réception et lecture

- **Bulle** :
  - avant téléchargement : un cadre aux proportions de la vidéo, avec « Vidéo · 0:24 · 3,4 Mo » et « Toucher pour télécharger » ;
  - après : la première image anonymisée et un bouton de lecture.
- **Lecture** :
  - en plein écran, depuis la mémoire, avec lecture, pause et retour ;
  - elle s'arrête au verrouillage ;
  - jamais exportable.
- **Suppression** : avec son message, comme les photos.

## Vérification

- **Tests JVM** :
  - masques dans le temps : fenêtre, agrandissement, comblement d'un trou, aucune image sans masque autour d'une détection ;
  - dimensions de sortie selon la source et la rotation ;
  - rééchantillonneur (réduction et rotation) ;
  - écrivain MP4 (structure des boîtes) ;
  - codage et décodage de `Video`, refus hors palier.
- **Tests sur appareil** :
  - aller-retour : vidéo synthétique avec un visage, traitée, puis relue par `MediaExtractor` ;
  - durée, dimensions et taille conformes ;
  - pas de piste de métadonnées ;
  - parts de stockage ;
  - envoi et réception par le faux mesh.
- **Essai réel** : une vidéo de la galerie de l'émulateur envoyée entre les deux apps à travers le mesh du Pi, puis lue.
  - À refaire sur un vrai téléphone, avec un vrai visage et la caméra de l'app.

## Points laissés au développeur

- Valeurs fines : seuil de détection, fenêtre de 0,4 seconde, marge de 30 %, débit visé. À ajuster sur un vrai téléphone si besoin.
- Forme exacte de l'écrivain MP4, et part de 1 Mio dans la nouvelle table.

## Décisions prises en cours de route

- **Ovale des masques** : celui des photos (élargi de 30 %, allongé de 40 %, remonté sur le front), soit au moins les 30 % prévus. Un visage à moitié hors champ garde son ovale entier.
- **Dimensions** : le petit côté reste à 480 quand le grand dépasse 848 de moins de 1 % (le 16:9 donne 848×480) ; au-delà, c'est le grand côté qui est plafonné (le 21:9 donne 848×352).
- **Retard de l'encodeur AAC** : les deux premières trames (2 048 échantillons) sont sautées plutôt que décrites par une liste d'édition, mal lue avant Android 10.
- **Débit** : le débit demandé est ramené dans la plage de l'encodeur, sinon Android ne trouve aucun encodeur.
- **Caméra de l'app** : l'image est réduite au format de sortie dès l'enregistrement et l'orientation notée dans le MP4 ; la seconde passe la reporte sur les pixels.
- **Reprise de l'envoi** : elle vaut pour toutes les pièces jointes. Une reprise qui échoue à son tour efface ses morceaux scellés, et l'essai suivant refait une fermeture neuve (la boîte a pu expirer).
- **Débit réduit** : le flux LARGE passe à 5 paquets par seconde tant qu'un dépôt de 4 Mio est en cours ; les relèves gardent leur rythme.
- **Texte d'attente** : « Comptez jusqu'à quelques minutes pour une vidéo de 30 secondes », d'après les mesures ci-dessous.

## Mesures (émulateur, 2026-12-05)

- **Traitement** : 8 s de vidéo en environ 20 s ; 28 s en 133 s (détection, voix, deux passes). Plus lent que la durée de la vidéo sur l'émulateur, à mesurer sur un vrai téléphone.
- **Envoi au palier de 4 Mio** (3,3 Mo, 132 morceaux) à travers le mesh du Pi : 88 s, dépôt et vérification compris.
- **Téléchargement** par le destinataire : 44 s.
- **Essai réel** : vidéos de la galerie envoyées dans les deux sens entre l'app de debug et l'app release, reçues, téléchargées et lues en plein écran, visages masqués.
  - Le premier envoi (vers l'app release, tout juste réinstallée et verrouillée) n'est jamais arrivé ; les suivants oui. Cause inconnue : l'app release n'écrit aucun journal, et le cas ne s'est pas reproduit.
- **Reste à faire** : la caméra de l'app sur un vrai téléphone (la caméra de l'émulateur ne filme qu'une scène virtuelle) et la vérification allégée E28 du serveur v0.5.0, dès sa publication.

