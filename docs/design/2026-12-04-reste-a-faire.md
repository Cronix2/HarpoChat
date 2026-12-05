# Ce qui reste à faire

**Date :** 2026-12-04. Liste établie à partir de toutes les décisions du projet, de la plus utile à la plus lointaine.

## Déjà fait

- **Façade** : calculatrice crédible, code secret et code d'effacement choisis au premier lancement, effacement silencieux, verrouillage automatique, captures bloquées.
- **Contacts** :
  - ajout seulement par consentement (QR en personne ou invitation à distance, code de contrôle) ;
  - vérification après coup en personne : code de sécurité de 60 chiffres, QR à scanner ou chiffres à comparer ;
  - contacts d'avant Olm archivés (lecture seule), à rajouter ou supprimer ; ancien chiffrement retiré ;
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

## À faire

### 1. Médias anonymisés (le plus marquant pour le jury)

- **Photos, points restants** :
  - aperçu de la caméra à vérifier sur un vrai téléphone (noir sur l'émulateur) ;
  - APK limité à arm64 (environ 21 Mo au lieu de 42,6 Mo), à publier en plus si souhaité.
- **Transport des pièces jointes** : fait (P2), décision du 2026-12-04 (« atténuer »).
  - Morceaux de 32 Ko (paquets LARGE) déposés dans une boîte éphémère.
  - Chiffrement par morceaux fourni par le noyau (`attachmentSeal` et `attachmentOpen`).
  - Côté serveur, un seul ajout : E27, des réponses FETCH en LARGE.
  - **Volume visible, atténué (décision du 2026-12-04)** : un observateur voit qu'un téléphone envoie un média, mais ni à qui ni quoi. Atténuation retenue :
    - média bourré à un palier fixe (256 Ko, 1 Mo, 4 Mo) ;
    - plafond de 4 Mo ;
    - flux d'envoi séparé, seulement app ouverte ;
    - téléchargement à la demande.

- **Scanner QR** : il passe par ML Kit de Google (services Google), qui envoie des statistiques d'utilisation à Google. À remplacer par un décodeur local si l'on veut supprimer tout échange avec Google.

### 2. Suppression et captures

Fait (note `2026-12-04-suppression-captures-design.md`) : suppression de ses propres messages chez tous, et signalement des tentatives de capture (Android 14+) et d'enregistrement (Android 15+).

### 3. Contacts

- **Accusés de lecture** (« lu ») : le statut existe, l'envoi non. C'est optionnel : un accusé de lecture renseigne aussi l'autre sur votre activité.

### 4. Réseau et confidentialité

- **Anonymat réel** : il faut des nœuds tenus par au moins deux opérateurs différents. Aujourd'hui, les 3 nœuds tournent sur le Pi d'une seule personne.
  - Le second nœud racine prévu (VPS) reste à installer.
  - Puis environ 5 nœuds bénévoles, par parrainage.
- **Réception app verrouillée** :
  - proposer l'exclusion de l'optimisation de batterie (mode Doze) ;
  - relancer le service après un redémarrage du téléphone, ce qui demande la permission de démarrage automatique.
- Juste après le verrouillage, le temps réel met quelques minutes à revenir (les abonnements repartent à 0,1 paquet/s).

### 5. Groupes, points laissés de côté

- Une simple clé de session reçue déclenche la notification d'arrière-plan sans message à lire.
- Un invité reste « En attente de l'administrateur » si le groupe s'est rempli entre-temps.
- Il n'y a pas de transfert du rôle d'administrateur : il ne peut que dissoudre.
- Une erreur pendant une action de groupe n'est pas affichée à l'écran.
- **Diffusion** (un expéditeur, des destinataires qui ne se voient pas) : reportée.

### 6. Qualité et livraison

- Faire tourner les tests sur appareil dans la CI : ils passent aujourd'hui à la main, sur l'émulateur.
- La procédure de signature locale n'est pas documentée. Le fichier de notes du keystore est introuvable sur ce poste ; la CI, elle, signe avec ses secrets.
- **Option à long terme** : effacement automatique après une longue inactivité.
