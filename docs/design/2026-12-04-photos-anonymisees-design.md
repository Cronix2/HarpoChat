# Photos anonymisées (lot P1)

**Date :** 2026-12-04. **Décisions du porteur du projet :**
- les visages détectés sont masqués d'office, un appui démasque un visage ;
- on peut masquer à la main une zone oubliée ;
- la détection se fait sur le téléphone avec le modèle ouvert YuNet, sans aucun échange avec l'extérieur ;
- la photo vient de la galerie ou d'une caméra intégrée à l'app, au choix.

**Ne dépend pas du serveur.** L'envoi de la photo viendra avec le lot P2 (transport des pièces jointes), sur la même branche. Il s'appuie sur le noyau v0.4.0 : `attachmentSeal`, `attachmentOpen` et E27.

## Objectif

Envoyer une photo sans révéler qui y figure ni où elle a été prise.

- L'app trouve les visages et les masque avant même que l'utilisateur ne touche à quoi que ce soit.
- L'utilisateur vérifie, démasque un visage qu'il veut garder et masque au doigt ce que la détection a raté : un visage de profil, un tatouage, une plaque, un nom sur une boîte aux lettres.
- Le masque est gravé dans une nouvelle image. Rien ne permet de retrouver ce qu'il y avait dessous.
- La position GPS, l'appareil, la date et toutes les autres métadonnées disparaissent.

Le masquage par défaut est la règle de sécurité centrale. Un oubli de l'utilisateur doit laisser un visage caché, pas un visage visible.

## Ce qui ne doit jamais arriver

- La détection ouvre une connexion réseau, ou la photo quitte le téléphone avant son envoi chiffré.
- La photo d'origine, ou une version non masquée, est écrite sur le stockage de l'app, même temporairement.
- Un masque peut être inversé. Un flou ou une pixellisation laissent passer de l'information sur le visage : ils sont exclus.
- La photo envoyée contient encore des métadonnées EXIF, XMP ou IPTC.
- La façade réclame une permission au démarrage, ou une permission photos ou stockage. La seule nouvelle permission, la caméra, n'est demandée qu'au premier appui sur « Caméra » (voir « Caméra intégrée »).
- Une photo prise avec la caméra intégrée laisse une trace dans la galerie ou dans un fichier.
- L'éditeur reste affiché, ou la photo reste en mémoire, après le verrouillage.

## Hors périmètre

- **L'envoi et l'affichage dans la conversation** : lot P2. À la fin de P1, l'éditeur produit l'image finale en mémoire. Le bouton « Envoyer » est visible mais inactif, avec la mention « L'envoi des photos arrive avec la prochaine version du réseau ».
- La vidéo et la voix transformée : lots suivants.
- Masquer automatiquement autre chose que des visages (plaques, textes, tatouages) : le pinceau le permet à la main.
- La reconnaissance de visages : on détecte qu'il y a un visage, jamais de qui il s'agit.

## Approches considérées pour la détection

| Approche | Pour | Contre |
|---|---|---|
| **YuNet, modèle ouvert livré dans l'app** | Licence MIT, environ 230 Ko, bon sur les visages difficiles (AP 0,71 sur WIDER Face « hard ») ; aucune connexion | Il faut un moteur d'exécution et écrire le décodage des sorties |
| ML Kit de Google, livré dans l'app | Le plus simple ; bonne qualité | Envoie à Google des statistiques d'utilisation (modèle d'appareil, format des images, événements) et peut contacter Google pour des mises à jour |
| Détecteur intégré à Android (`android.media.FaceDetector`) | Rien à ajouter | Ne voit que les visages de face, yeux visibles : le masquage d'office raterait trop de visages |

**Retenue par le porteur du projet : YuNet.**

### Moteur d'exécution

Cette partie est un **choix du développeur**, pris après le vote.

| Moteur | Poids ajouté à l'APK (3 architectures) |
|---|---|
| ONNX Runtime, qui lit le modèle d'origine | Environ 20 Mo (archive Maven de 28 Mo pour 4 architectures) |
| **LiteRT (TensorFlow Lite)**, avec le modèle converti une fois pour toutes | **Environ 5 Mo** (archive de 6,2 Mo pour 4 architectures) |

- **Choix : LiteRT**, soit à peu près 25 % de plus sur un APK release d'environ 23 Mo. LiteRT n'ouvre aucune connexion.
- **Mesure après coup** : l'APK release universel passe de 27,6 Mo (v1.0.15) à 42,6 Mo, soit +15 Mo et non +5 Mo.
  - Les archives Maven sont compressées, mais l'APK garde les bibliothèques natives non compressées (alignement des pages de 16 Ko). LiteRT y pèse 13,4 Mo pour les trois architectures, dont 4,5 Mo pour arm64.
  - Un APK limité à arm64, l'architecture des téléphones actuels, pèserait environ 21 Mo, photos comprises.
- **Conversion** :
  - le modèle `face_detection_yunet_2023mar.onnx` (OpenCV Zoo) est converti en `.tflite` par un script commité, `scripts/convert-yunet.sh`, avec onnx2tf ;
  - le fichier converti est commité dans `app/src/main/assets/` ;
  - sa provenance et les empreintes SHA-256 des deux fichiers sont notées à côté.
- **Repli** : si les sorties converties s'écartent du modèle d'origine (test de comparaison sur les images de test), on passe à ONNX Runtime.
- **Pages de 16 Ko** : utiliser une version de LiteRT dont les bibliothèques natives sont alignées sur 16 Ko (Android 15 et plus).

## Parcours

1. **Joindre.** Dans « Joindre », deux lignes deviennent actives :
   - **« Caméra »** ouvre la caméra intégrée (voir plus bas) ;
   - **« Galerie »** ouvre le sélecteur de photos du système (`PickVisualMedia`, images seulement), qui ne demande aucune permission. Le verrouillage automatique est suspendu pendant le sélecteur, comme pour le scanner QR (`AppLock.expectExternalActivity`).
2. **Chargement.** L'image est lue en mémoire depuis l'URI du sélecteur et redressée selon son orientation EXIF.
   - Elle est réduite à **1600 px sur le grand côté**.
   - Elle n'est jamais copiée sur le disque.
3. **Détection.** Pendant la détection, l'image s'affiche voilée, avec la mention « Recherche des visages… ». La détection prend moins de deux secondes sur un téléphone moyen.
4. **Éditeur.** Chaque visage trouvé est couvert d'un masque. L'utilisateur peut alors :
   - **toucher un masque de visage** : le visage réapparaît, entouré d'un fin contour pointillé menthe ; un nouvel appui le remasque ;
   - **glisser un doigt** : il peint un trait de masque, sur une épaisseur réglable (deux tailles) ;
   - **pincer à deux doigts** : zoomer et se déplacer, pour les petits visages ;
   - **« Annuler »** : défaire la dernière action, appui sur un visage ou trait de pinceau ;
   - lire en bas le compteur « 3 visages masqués », et la mention « Aucun visage trouvé, masquez à la main si besoin » quand il n'y en a pas.
5. **Valider.** L'image finale est gravée en mémoire : masques appliqués, puis réencodage JPEG. Cette version est prête pour P2.

```
+--------------------------------------+
|  <-   Photo                 Annuler  |
|                                      |
|     +----------------------------+   |
|     |   ####        ####         |   |
|     |   ####        ####   .--.  |   |
|     |                     : :) : |   |   #### = masque (bruit opaque)
|     |  ~~~~~~~~~~~ (trait)  '--' |   |   pointillés = visage démasqué
|     +----------------------------+   |
|                                      |
|   3 visages masqués  ·  1 visible    |
|   Pinceau  [ fin | large ]           |
|   [        Envoyer (bientôt)       ] |
+--------------------------------------+
```

## Caméra intégrée

**Décision du porteur du projet :** une caméra dans l'app, en plus de la galerie, pour la simplicité d'usage.

- **Bibliothèque** : CameraX (`androidx.camera`), un écran de l'app et non une activité externe. Le verrouillage automatique reste donc actif normalement.
- **Capture en mémoire** : `ImageCapture.takePicture` avec un rappel en mémoire (`OnImageCapturedCallback`). L'image ne passe par aucun fichier, aucune copie ne va dans la galerie.
- **Écran** :
  - aperçu plein écran ;
  - un déclencheur ;
  - bascule avant et arrière ;
  - fermeture.
  La photo prise va directement dans l'éditeur.
- **Permission** :
  - la permission `CAMERA` est déclarée dans le manifeste et demandée seulement au premier appui sur « Caméra ». Elle n'est jamais demandée au démarrage ni depuis la calculatrice ;
  - en cas de refus, une ligne l'explique et propose la galerie ;
  - la caméra n'est pas déclarée comme matériel obligatoire (`required="false"`).
- **Conséquence assumée** : la permission caméra apparaît dans les réglages Android de l'app. Le README cesse d'annoncer « aucune permission caméra ».

## Masque

- **Forme** : une ellipse autour du cadre du visage, élargie de 30 % en largeur et de 40 % en hauteur, et décalée vers le haut pour couvrir les cheveux et le front. Elle est découpée aux bords de l'image.
- **Remplissage** :
  - un bruit opaque à gros grains de 6 px, gris tirés au hasard avec une légère teinte menthe, l'aspect « spoiler » ;
  - un nouvel aléa est tiré pour chaque image ;
  - le bruit ne dépend en rien des pixels d'origine ;
  - le bord est net : pas de fondu qui mélangerait des pixels d'origine.
- **Gravure** : les pixels couverts sont remplacés dans le tampon de l'image avant tout encodage. Ce tampon est un `IntArray` traité par une fonction pure, testable en JVM.
- **Encodage** : `Bitmap.compress(JPEG)` n'écrit aucune métadonnée.
  - Qualité 80, abaissée par paliers jusqu'à 60 si l'image dépasse 1 Mo, pour tenir dans le palier de 1 Mo de P2.
  - Une vérification sur appareil s'assure qu'aucun segment APP1 (EXIF ou XMP) ni APP13 (IPTC) n'est présent.

## Détection

- **Format d'entrée** : YuNet 2023mar prend une entrée de taille fixe, 640 × 640. On l'utilise de deux façons :
  - **une passe sur l'image entière**, réduite et complétée par des bandes ;
  - **une passe par tuiles** quand l'image fait plus de 1000 px sur le grand côté : tuiles de 640 px qui se chevauchent de 20 %, pour voir les visages lointains.
- **Fusion** : les cadres des deux passes sont ramenés en coordonnées de l'image, puis fusionnés par suppression des non-maxima (IoU 0,3).
- **Seuil de score : 0,5**, bas exprès. Masquer une fausse détection ne coûte qu'un appui. Rater un visage peut coûter cher.
- **Décodage des sorties** : les sorties (classe, objet, cadre et points de repère, aux pas 8, 16 et 32) sont décodées en Kotlin pur, sans dépendance, et testées en JVM sur des tenseurs de référence.
- **Exécution** : la détection tourne hors du fil de l'interface. Elle est annulée si l'utilisateur quitte l'éditeur ou si l'app se verrouille.

## Mémoire et verrouillage

- **Où vit l'état** : l'image, la liste des masques et l'historique d'annulation vivent dans l'état de l'éditeur, en mémoire seulement.
- **Au verrouillage**, l'éditeur est démonté avec le reste de l'espace privé. Les références aux images sont lâchées et la détection en cours est annulée.
- **Écran protégé** : l'éditeur hérite des protections de l'app : captures bloquées et vignette des apps récentes masquée.

## Code

| Fichier | Rôle |
|---|---|
| `media/FaceDetector.kt` | Charge le modèle LiteRT, prépare l'entrée, passe entière et tuiles, fusion |
| `media/YuNetDecoder.kt` | Décodage pur des sorties, suppression des non-maxima (JVM) |
| `media/MaskGeometry.kt` | Ellipse élargie, découpe, traits du pinceau (JVM) |
| `media/MaskBaker.kt` | Gravure dans un `IntArray`, puis encodage JPEG et paliers de qualité |
| `media/PhotoLoader.kt` | Lecture depuis l'URI, orientation, réduction |
| `media/CameraScreen.kt` | Aperçu CameraX, capture en mémoire, demande de permission |
| `media/PhotoEditorScreen.kt` | Éditeur : masques, pinceau, zoom, annulation, compteur |
| `ui/ChatScreen.kt` | « Joindre » : ligne Photo active, lancement du sélecteur |
| `navigation/PrivateNavHost.kt` | Route `photo/{threadId}` |

**Dépendances ajoutées** : LiteRT, CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) et `androidx.exifinterface`, pour l'orientation.

## Vérification

- **Tests JVM** :
  - décodage YuNet sur tenseurs de référence ;
  - suppression des non-maxima ;
  - géométrie : élargissement, découpe aux bords, coordonnées des tuiles ;
  - gravure : tous les pixels du masque sont remplacés, aucun pixel hors du masque ne change, et deux gravures de la même image donnent un bruit différent ;
  - pile d'annulation de l'éditeur.
- **Tests sur appareil** :
  - **détection** sur quelques photos de test libres de droits, du domaine public ou CC0, dont la provenance est notée. Visages de face, de profil, petits et lointains ;
  - **conversion du modèle** : comparaison avec les sorties attendues ;
  - **métadonnées** : la sortie JPEG ne contient aucun segment EXIF, XMP ni IPTC, même quand l'entrée porte des coordonnées GPS ;
  - **poids** : la sortie tient sous 1 Mo.
- **Essai sur émulateur** :
  - photos poussées dans la galerie par adb, sélection, masques d'office, démasquage, pinceau, annulation ;
  - caméra de l'émulateur : demande de permission au premier appui, refus puis repli sur la galerie, capture, puis aucun nouveau fichier dans la galerie ni dans le stockage de l'app ;
  - verrouillage pendant l'édition : retour à la calculatrice, et l'éditeur ne réapparaît pas.
- La suite JVM, le lint et la CI sont verts.
- Le poids de l'APK avant et après est noté dans la PR.

## Choix du développeur

- **Moteur LiteRT** plutôt qu'ONNX Runtime, pour le poids (voir plus haut).
- **Caméra intégrée plutôt que l'appareil photo du système** : ce dernier garde souvent une copie non masquée dans la galerie.
- **Valeurs réglables après essai** : 1600 px, qualité 80 à 60, seuil 0,5, marges de l'ellipse, grain de 6 px.
- **Images de test** : choix des photos libres de droits.

## Suite : lot P2

Après la version serveur avec E27 et les fonctions de pièces jointes du noyau :
- nouveau type de message « pièce jointe » (référence, clé, palier) ;
- dépôt par morceaux dans une boîte éphémère ;
- téléchargement à la demande ;
- affichage dans la bulle.

P2 fera l'objet de sa propre note, avec le format exact donné par l'équipe serveur.
