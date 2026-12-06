# Ce qui reste à faire

**Date :** 2026-12-04. Liste établie à partir de toutes les décisions du projet, de la plus utile à la plus lointaine.

## Déjà fait

- **Façade** : calculatrice crédible, code secret et code d'effacement choisis au premier lancement, effacement silencieux, verrouillage automatique, captures bloquées.
- **Contacts** :
  - ajout seulement par consentement (QR en personne ou invitation à distance, code de contrôle) ;
  - vérification après coup en personne : code de sécurité de 60 chiffres, QR à scanner ou chiffres à comparer ;
  - contacts d'avant Olm archivés (lecture seule), à rajouter ou supprimer ; ancien chiffrement retiré ;
  - scanner de QR local (ZXing et caméra de l'app), sans aucun service Google ;
  - nom généré à l'ajout, renommable ;
  - chiffrement Olm à double cliquet.
- **Réseau** : mesh multi-sauts à 3 nœuds, trafic de couverture, boîtes sans historique au-delà de 7 jours, réception app verrouillée (PUSH en quelques secondes).
- **Groupes** :
  - appartenance, générations et noms générés ;
  - messages par boîte partagée et Megolm ;
  - reconnaissance des contacts, mentions, départ, réglages de l'administrateur.
- **Livraison** : APK signé publié à chaque fusion dans `main`, README à jour.
- **Ressenti** : animations sur ressorts (écrans, listes, bulles, boutons).
- **Messages vocaux à voix transformée** (note `2026-12-05-voix-transformee-design.md`) : resynthèse sur le téléphone, hauteur remplacée, timbre lissé et normalisé, brut jamais écrit ni rejouable ; même transport que les photos.
- **Vidéos anonymisées** (note `2026-12-05-video-anonymisee-design.md`) : 30 s, caméra de l'app ou galerie, visages masqués en deux passes, voix transformée, palier de 4 Mio.
- **Photos anonymisées (P1 et P2)** : détection des visages sur le téléphone, masques d'office, pinceau, caméra intégrée et galerie, image réencodée sans métadonnées ; envoi par morceaux chiffrés dans une boîte éphémère, à un contact ou à un groupe, téléchargement à la demande.
- **Finitions du 2026-12-06** (notes `2026-12-06-finitions-design.md` et `2026-12-06-transfert-admin-design.md`) :
  - accusés de lecture en option, réciproques ;
  - effacement après une longue inactivité (7, 30 ou 90 jours) ; l'effacement supprime désormais toutes les bases et préférences, et les traces de l'ancien scanner de Google sont retirées ;
  - transfert du rôle d'administrateur, invité prévenu quand le groupe est plein, erreurs des actions de groupe affichées ;
  - réception relancée au démarrage du téléphone, exclusion de l'économie de batterie, temps réel plus rapide après verrouillage, deux cas de message perdu corrigés ;
  - vérification allégée des envois (serveur v0.5.0, E28) ;
  - APK arm64 publié en plus, procédure de signature documentée (`docs/SIGNING.md`).

- **Confort et sécurité du 2026-12-06** (note `2026-12-06-confort-securite-design.md`) :
  - déverrouillage en une seconde environ, vibration nette, blocage progressif après 5 codes faux ;
  - galerie des médias par conversation et globale ;
  - images de contact tirées de l'animal du nom généré (game-icons.net, CC BY 3.0) ;
  - messages rejetés et messages jamais remis signalés ;
  - alerte quand un service peut lire l'écran ou qu'une fenêtre le recouvre ;
  - suppression d'un contact actuel ;
  - chargements sans saut ;
  - code leurre, qui ouvre un espace factice sans réseau (note `2026-12-06-code-leurre-design.md`).

- **Fiabilité du 2026-12-06** (note `2026-12-06-fiabilite-design.md`) :
  - dépendances inutiles retirées ;
  - build reproductible lancé à la main ;
  - journal des incidents local ;
  - masques noirs ;
  - débit app verrouillée à 0,5 paquet/s ;
  - bouton de vérification réservé aux contacts invités à distance.

## À faire

### 0. Lots décidés le 2026-12-06 (après l'évaluation de l'app)

Dans cet ordre, un lot par PR :
1. **Conversation**, inspirée de WhatsApp et de Discord :
   - coches d'état (envoyé, remis, lu) ;
   - séparateurs de date ;
   - glisser un message vers la gauche pour ses infos (date, heure, état), vers la droite pour y répondre ;
   - réponse citée, mise en forme (gras, italique, souligné, barré, surligné, citation) ;
   - spoilers sur du texte, une image, une vidéo ou un vocal.
2. **Apparence** :
   - thème clair ;
   - refonte complète des réglages et de la fiche du contact (moins de texte) ;
   - accessibilité : descriptions pour TalkBack, affichage correct avec la plus grande taille de police.
3. **Vidéo sur la carte graphique** :
   - traitement des images par OpenGL ;
   - un seul décodage ;
   - débit estimé pour éviter le second encodage.
   - Aucun visage ne doit rester visible.
4. **Listes de diffusion** : un message envoyé séparément à plusieurs contacts, qui ne se voient pas. Un média n'est déposé qu'une fois, la même clé part à chacun (conseil de l'équipe serveur).
5. **Chiffrement regroupé dans le noyau** (corekit v0.6.0, avec l'équipe serveur) :
   - appairage, enveloppes des contacts et des groupes, bourrage ;
   - par des opérations de haut niveau (choix du porteur du projet), formats inchangés octet pour octet ;
   - Bouncy Castle quitte l'app.

Restent aussi des points qui dépendent d'autres personnes ou d'un choix futur.

### 1. Hors de l'app

- **Anonymat réel du réseau** : il faut des nœuds tenus par au moins deux opérateurs différents. Aujourd'hui, les 3 nœuds tournent sur le Pi d'une seule personne.
  - Le second nœud racine prévu (VPS) reste à installer.
  - Puis environ 5 nœuds bénévoles, par parrainage.
- **Serveur v0.5.1** (PR #21 côté serveur) : un changement de débit s'applique tout de suite. Elle complète le temps réel plus rapide après verrouillage.
- **Relecture de sécurité par un tiers** : prise en charge par le porteur du projet.

### 2. Essais sur de vrais téléphones

- Faits par le porteur du projet, y compris sur GrapheneOS (Android sans services Google) : l'app y fonctionne.
- Reste à essayer : la diffusion, une fois construite.

### 3. Limites connues, documentées

- Une simple clé de session de groupe reçue app verrouillée déclenche la notification « Nouveau résultat » sans message à lire : le service ne peut pas la distinguer sans déchiffrer.
- Le transfert du rôle d'administrateur n'est possible que vers un membre qui connaît tous les autres.
- Le volume d'un envoi de média reste visible sur le réseau, atténué par les paliers (décision du 2026-12-04).
- Code leurre : une analyse des fichiers du téléphone montre que la base factice contient des données (sa taille), sans pouvoir les lire. Jugé suffisant par le porteur du projet (2026-12-06).

### 4. Écarté

- **Tests sur appareil dans la CI** : trop longs (décision du porteur du projet, 2026-12-06). Ils passent à la main sur l'émulateur.
- **Remplacer LiteRT, passer de JNA à JNI, découper `PostOffice`** : aucun gain pratique (2026-12-06).
