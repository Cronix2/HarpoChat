# Suppression chez les deux et signalement des captures

**Date :** 2026-12-04. **Décision du porteur du projet :** on ne supprime chez les autres que ses propres messages, dans une conversation comme dans un groupe. L'administrateur n'a pas de droit particulier.

**Ne touche pas le serveur** : deux nouveaux types de message chiffrés de bout en bout.

## Suppression

- **Appui long sur une bulle** :
  - sur mon message : « Supprimer pour tout le monde » ou « Supprimer pour moi » ;
  - sur un message reçu : « Supprimer pour moi » seulement.
- **Effet** :
  - le message disparaît sans laisser de trace, pas de ligne « message supprimé » : c'est plus discret ;
  - sa photo part avec lui, dans la base chiffrée où `secure_delete` est actif ;
  - un message encore en file d'envoi est retiré de la file.
- **Message `AppMessage.Delete` (type 10)** : il contient la liste des id à supprimer (50 au plus). Il passe par Olm pour un contact et par Megolm pour un groupe.
- **Vérification de l'auteur** :
  - le destinataire n'efface que les messages dont l'expéditeur est celui du `Delete` : « peer » pour un contact, `rank:N` pour le membre N d'un groupe ;
  - une demande sur le message de quelqu'un d'autre est ignorée.
- **Ordre d'arrivée** :
  - le mesh peut livrer le `Delete` avant le message qu'il vise ;
  - l'id est donc noté comme effacé (`seen_blobs`, clé `del:id`, purgé comme les autres entrées), et le message est ignoré s'il arrive ensuite ;
  - l'auteur est revérifié à ce moment-là.
- **Limite connue** : un téléphone hors ligne pendant 7 jours ne reçoit plus rien, ni le message ni sa suppression.

## Signalement des captures

- **Détection** :
  - Android 14 et plus (`registerScreenCaptureCallback`) : capture d'écran ;
  - Android 15 et plus (`addScreenRecordingCallback`) : enregistrement de l'écran ;
  - les captures restent bloquées comme avant, et le signalement porte sur la **tentative** ;
  - avant Android 14, rien n'est détecté.
- **Permissions** : `DETECT_SCREEN_CAPTURE` et `DETECT_SCREEN_RECORDING`, deux permissions normales, sans demande à l'utilisateur.
- **Signalement** : seulement quand une conversation est ouverte, à ses interlocuteurs (un contact, ou le groupe).
  - **Message `AppMessage.Capture` (type 11)** : id, date, et sorte (capture ou enregistrement).
  - Un enregistrement en cours n'est signalé qu'une fois.
- **Affichage** : une ligne centrée dans la conversation :
  - chez l'autre : « Bob a tenté une capture d'écran » ;
  - chez moi : « Capture d'écran signalée ».
  - La liste des conversations montre « Capture d'écran signalée ».
  - Ces lignes sont des messages « système » : `sender` vaut `sys:` suivi de l'auteur, et elles suivent la durée de vie éphémère du fil.

## Vérification

- **Tests JVM** : codage et décodage de `Delete` et `Capture`, refus d'une liste vide ou trop longue.
- **Tests sur appareil** :
  - dans un groupe, l'auteur supprime son message chez les autres ; un autre membre ne le peut pas ;
  - un `Delete` reçu avant son message ;
  - une photo supprimée avec son message ;
  - un signalement de capture reçu.
- **Essai sur l'émulateur** :
  - suppression entre les deux apps ;
  - capture déclenchée par `adb shell input keyevent 120`.
