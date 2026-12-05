# Messages vocaux à voix transformée

**Date :** 2026-12-05.

**Décision du porteur du projet** : resynthèse de la voix (piste 1), avec une intonation atténuée.

**Ne touche pas le serveur** : un nouveau type de message chiffré, transporté comme les photos.

## But

- Envoyer un message vocal dont la voix ne permet pas de reconnaître la personne, même pour un proche.
- Personne ne doit pouvoir retrouver la voix d'origine à partir du message reçu, ni le destinataire, ni un nœud du mesh, ni quelqu'un qui saisirait le téléphone.

**Hors sujet** :
- masquer les mots, l'accent ou les tournures de phrase ;
- la vidéo.

## Pistes étudiées

1. **Resynthèse (retenue)** :
   - le téléphone sépare la hauteur et le timbre, jette la vraie hauteur et simplifie le timbre ;
   - l'information perdue ne peut pas être recalculée ;
   - environ 1 000 lignes de Kotlin, aucune bibliothèque ajoutée.
2. **Transcription puis voix de synthèse** :
   - anonymat le plus fort ;
   - 60 à 100 Mo de modèles, français parfois mal reconnu, émotion perdue.
3. **Conversion par réseau de neurones** : trop lourde et trop lente sur un téléphone.

Un simple changement de hauteur a été écarté d'emblée : il s'inverse en quelques secondes.

## Transformation

Tout se fait sur le téléphone, en Kotlin pur.

- **Entrée** : son mono 16 kHz en 16 bits, en mémoire.
- **Analyse** : trames de 32 ms, toutes les 5 ms.
  - **Hauteur** : algorithme YIN, de 60 à 400 Hz, seuil 0,15. Une trame trop faible est traitée comme non voisée.
  - **Timbre** : enveloppe spectrale par cepstre tronqué à 24 coefficients.
    - Le détail fin de la voix (harmoniques, souffle propre à la personne) disparaît.
    - L'enveloppe est en plus lissée dans le temps sur 10 ms.
- **Hauteur artificielle** :
  - elle est centrée sur 140 Hz pour tout le monde, homme, femme ou enfant ;
  - seule la forme de l'intonation est gardée : les écarts à la moyenne, mis à l'échelle et bornés à deux écarts types, soit environ un demi-ton d'écart type ;
  - un lissage de 60 ms retire le vibrato et les micro-variations personnelles ;
  - la vraie hauteur moyenne et l'amplitude réelle de l'intonation ne sont pas transmises.
- **Longueur du conduit vocal normalisée** :
  - le téléphone mesure le centre de gravité spectral moyen de la voix entre 300 et 4 000 Hz ;
  - il étire ou comprime l'enveloppe pour ramener ce centre à une référence commune (1 450 Hz), dans la limite d'un facteur de 0,8 à 1,25 ;
  - une variation aléatoire de plus ou moins 3 % s'ajoute à chaque message ;
  - toutes les voix convergent ainsi vers le même timbre au lieu d'être seulement décalées.
- **Synthèse** :
  - excitation par impulsions à la hauteur artificielle sous 3 kHz, bruit au-dessus de 4,5 kHz, avec une transition entre les deux ;
  - bruit seul pour les sons non voisés ;
  - filtrage par l'enveloppe en phase minimale, puis addition des trames ;
  - même volume que l'entrée : un silence reste un silence (un volume cible fixe amplifierait le bruit de fond).
- **Prototype** : prototype Python, fichiers d'écoute fournis au porteur du projet le 2026-12-05.
  - Le Kotlin reprend les mêmes paramètres et donne le même spectrogramme sur les extraits d'écoute.
  - Des tests JVM figent le comportement.
  - La hauteur est calculée une trame sur deux (toutes les 10 ms), ce qui divise par deux le coût de YIN.
  - **Mesure** : 14 s de voix transformées en 0,6 s sur un ordinateur ; quelques secondes au plus sur un téléphone pour un vocal de 2 minutes.

## Ce qui reste et ce qui disparaît

| Disparaît | Reste |
|---|---|
| Hauteur réelle et son amplitude | Les mots, la vitesse, les pauses |
| Timbre fin, souffle, grain de la voix | L'accent et les tournures de phrase |
| Longueur du conduit vocal | La forme générale de l'intonation, atténuée |
| Vibrato et micro-intonation | Les bruits de fond, déformés mais audibles |

**Limite** : un proche peut encore reconnaître quelqu'un à sa façon de parler. L'écran d'aperçu le rappelle en une ligne.

## Enregistrement et envoi

- **Enregistrement** :
  - le bouton micro de la barre de saisie (champ vide) ouvre l'écran d'enregistrement ; la ligne « Message vocal » de la feuille « Joindre » aussi ;
  - on appuie pour démarrer et pour arrêter ;
  - 2 minutes au plus ;
  - la permission micro est demandée au premier vocal seulement, comme pour la caméra.
- **Aperçu** :
  - après l'arrêt, le téléphone transforme la voix (une barre de progression s'affiche) ;
  - on écoute **seulement la version transformée**, puis on choisit « Envoyer » ou « Supprimer » ;
  - la voix d'origine n'est jamais rejouable.
- **Mémoire** :
  - l'enregistrement brut reste en mémoire et n'est jamais écrit sur le disque ;
  - il est mis à zéro dès la fin de la transformation ;
  - le verrouillage de l'app ou son passage en arrière-plan arrête l'enregistrement et efface tout.
- **Codage** :
  - AAC-LC mono 16 kHz à 24 kbit/s, avec l'encodeur logiciel intégré d'Android (disponible dès Android 9, contrairement à Opus) ;
  - en **flux ADTS** plutôt qu'en MP4 : un conteneur MP4 exige un fichier, le flux ADTS reste entièrement en mémoire ;
  - l'encodeur ajoute un retard fixe de 2 048 échantillons (128 ms) en tête, retiré au décodage, puis le son est coupé à la durée annoncée ;
  - une minute fait environ 180 Ko : palier de 256 Kio jusqu'à environ une minute, puis palier de 1 Mio.
- **Transport** : identique aux photos (morceaux, boîte éphémère, clé envoyée après vérification des morceaux).
  - Le code d'envoi des photos est généralisé aux pièces jointes plutôt que dupliqué.
- **Message `AppMessage.Voice` (type 12)** :
  - mêmes champs de transport que la photo (secret, époque, clé, palier, longueur) ;
  - durée en millisecondes ;
  - 32 niveaux d'amplitude pour dessiner la forme d'onde dans la bulle avant téléchargement.

## Réception et lecture

- **Téléchargement** : à la demande, comme pour une photo : appuyer sur lecture télécharge puis joue.
- **Stockage** :
  - dans la table des pièces jointes de la base chiffrée ;
  - supprimé avec son message ;
  - jamais exportable.
- **Lecture** :
  - décodage en mémoire (trames ADTS données au décodeur intégré) puis `AudioTrack` ;
  - la lecture s'arrête au verrouillage ;
  - la bulle montre la forme d'onde, la durée et la progression.

## Vérification

- **Tests JVM** :
  - YIN retrouve la hauteur d'un signal synthétique ;
  - deux voix de hauteurs et de timbres différents ressortent avec la même hauteur moyenne et un timbre rapproché ;
  - l'intonation de sortie reste dans l'écart prévu ;
  - aucun pic n'apparaît à la hauteur d'origine ;
  - le facteur de conduit vocal est bien borné ;
  - codage et décodage de `Voice`.
- **Tests sur appareil** :
  - aller-retour AAC ;
  - envoi et réception par le faux mesh ;
  - suppression.
- **Essai réel** (2026-12-05) : deux vocaux (7 s et 3 s) envoyés de l'app de debug à l'app release à travers le mesh du Pi, en 9 morceaux chacun ; reçus, téléchargés et lus.
  - Le micro de l'émulateur ne fournit qu'un quasi-silence : le rendu sonore a été jugé sur les fichiers d'écoute, pas sur l'émulateur.
  - À refaire sur un vrai téléphone, avec une vraie voix.
