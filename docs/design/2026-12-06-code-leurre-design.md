# Code leurre

**Date :** 2026-12-06.

**Décisions du porteur du projet** (2026-12-06) :
- un troisième code, choisi dans Réglages, ouvre un espace factice crédible, sans réseau ;
- l'ouvrir ne remet pas à zéro le décompte d'effacement après inactivité : si le téléphone est saisi et que l'on fait ouvrir le leurre, les vraies données restent effacées à l'échéance ;
- il remet à zéro le compteur des codes faux, comme le bon code ;
- la réception en arrière-plan des vrais messages continue pendant qu'il est ouvert.

**Serveur** : rien ne change. L'espace factice n'émet rien.

## Usage

- Réglages, groupe « Codes », ligne « Code leurre » : le choisir, le changer ou le retirer.
- Il doit différer du code secret et du code d'effacement. Un changement de codes ne peut pas non plus reprendre le code leurre.
- Sur la calculatrice, ce code suivi d'un appui long ouvre l'espace factice, avec la même animation et la même vibration que le vrai.

## Coffre

- Un troisième emplacement de clé, de même forme que celui du code secret, enveloppe la clé de la base factice :
  - étirement PBKDF2, clé matérielle, AES-GCM ;
  - données associées propres à cet emplacement.
- **Il est toujours présent.** Sans code leurre, il enveloppe une clé aléatoire sous un secret aléatoire, oubliés aussitôt. Retirer le code leurre remet ce remplissage. Rien dans les préférences ne dit si un code leurre existe.
- Les installations antérieures reçoivent leur emplacement au premier déverrouillage avec le code secret.
- **Vérification** : les trois codes sont vérifiés à chaque essai, en parallèle. La durée est la même quel que soit le code tapé.
- Le code d'effacement passe toujours, même pendant un blocage. Pendant un blocage, le code leurre n'ouvre rien, comme le code secret.

## Base factice

- C'est un fichier séparé (`calc_history.db`), qui existe toujours :
  - créé à la configuration, ou au premier déverrouillage d'une installation antérieure ;
  - chiffré par une clé aléatoire perdue tant qu'aucun code leurre n'est choisi.
- Choisir un code leurre recrée la base avec sa clé.
- L'effacement, par le code d'effacement, l'inactivité ou « Tout effacer », la supprime avec le reste.
- Le fait qu'un code leurre soit choisi n'est noté que dans la vraie base chiffrée, pour l'affichage des réglages.

## Espace factice

- **Même interface que le vrai.** Seules différences :
  - le lien réseau est hors ligne : il n'émet rien et accepte chaque dépôt aussitôt ;
  - l'état affiché est celui d'un lien ordinaire sur le réseau de test ;
  - les messages passent à « envoyé » et ne sont jamais remis.
- **Contenu** : à la première ouverture, quatre conversations banales (soirée, notes de cours, footing, remerciements), datées des derniers jours, la plus récente de moins d'une heure, dont un message non lu.
  - Chaque contact a un nom et une image générés.
  - Chaque contact a une vraie session Olm, vers un compte jetable détruit aussitôt : l'envoi suit le chemin habituel.
- **Rafraîchissement** : si les conversations ont plus de deux jours, un court échange récent s'ajoute à l'ouverture.
- **Aucun accès au vrai téléphone** :
  - il ne lit ni ne vide la boîte de dépôt des vrais messages ;
  - il ne modifie pas la liste des boîtes du service d'arrière-plan ;
  - ses réglages n'affichent ni les codes, ni le blocage, ni la réception en arrière-plan, qui agissent sur l'appareil.
  - « Tout effacer maintenant » y reste : il efface vraiment tout.
- **Service d'arrière-plan** : il garde son lien pendant que le leurre est ouvert, et range le courrier comme app verrouillée. Il n'affiche pas « Nouveau résultat », ce qui trahirait l'autre espace.

## Limites

- **Analyse des fichiers** : la base factice grossit une fois garnie. Quelqu'un qui copie les fichiers du téléphone peut voir qu'elle contient des données, sans pouvoir les lire.
  - Le leurre protège contre « montrez-moi vos messages », pas contre une analyse des fichiers.
- Une personne qui connaît bien l'app peut remarquer les réglages réduits.
- Ajouter un contact depuis l'espace factice ne mène nulle part : l'invitation part vers un lien hors ligne.

## Vérification

- **JVM** :
  - `VaultTest` : emplacement toujours présent et de même forme, ouverture, refus d'un code déjà pris, retrait, changement de codes, installation antérieure ;
  - `AttemptGuardTest` : leurre pendant un blocage ;
  - `DecoyTest` : scénarios datés, rafraîchissement, aucun emoji.
- **Sur appareil** : `DecoyOnDeviceTest` (garni une fois, envoi « envoyé » sans réseau, rafraîchissement). Suite complète : 111 tests réussis.
- **Essais réels** :
  - code déjà pris refusé ;
  - code leurre enregistré ;
  - espace factice garni, envoi « envoyé », réglages réduits ;
  - le vrai code rouvre le vrai espace, sans trace du leurre ;
  - l'app release antérieure se déverrouille après mise à jour, données intactes.
- **Non essayé en réel** : le service d'arrière-plan pendant le leurre (réception désactivée sur l'émulateur).
