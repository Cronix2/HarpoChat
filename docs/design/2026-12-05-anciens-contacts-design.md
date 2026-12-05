# Anciens contacts appairés avant Olm

**Date :** 2026-12-05.

**Décision du porteur du projet** : conversation en lecture seule et nouvel ajout (piste 1).

**Ne touche pas le serveur.**

## Constat

- Un contact appairé avant Olm n'a pas de clé d'identité (`peers.peerIdentity` nul).
- Ses messages passaient par l'ancien chiffrement (`PairCipher`) : une clé fixe par sens, sans confidentialité persistante. Si cette clé fuit, tout l'historique devient lisible.
- Ce contact ne peut ni être vérifié, ni être invité dans un groupe, et rien ne le distingue dans la liste.
- Seuls les téléphones de test en ont.

## Pistes étudiées

1. **Lecture seule et nouvel ajout (retenue)** : l'ancien chiffrement disparaît entièrement ; l'historique reste lisible sur le téléphone.
2. **Mise à niveau automatique par l'ancien canal** : un protocole de plus pour une poignée de contacts, et pas plus sûr que l'ancien canal.
3. **Suppression d'office** : l'historique serait perdu sans prévenir.

## Comportement

- **Liste** : le contact porte la mention « Ancien chiffrement » à la place de « À vérifier ».
- **Conversation** :
  - un bandeau explique la situation, avec « Ajouter à nouveau » (écran d'ajout) et « Supprimer le contact » (confirmation dans la page) ;
  - la saisie est remplacée par « Conversation archivée » : ni texte, ni photo, ni vocal ;
  - la ligne « Contact non vérifié » et le bouton de vérification de la fiche disparaissent pour ce contact.
- **Réseau** :
  - les boîtes de ces contacts ne sont plus surveillées ;
  - rien ne leur est plus envoyé, ni message, ni accusé de réception ;
  - `PairCipher` est retiré du code.
- **Suppression du contact**, sur ce téléphone seulement, en une transaction :
  - messages, pièces jointes et envois en attente vers sa boîte ;
  - invitations de groupe reçues de lui, et lien « membre reconnu » dans les groupes ;
  - ses clés (ligne `peers`) et la conversation.
  - Elle est réservée aux anciens contacts : un contact Olm est refusé (sa suppression soulèverait d'autres questions, groupes et cliquet en cours).
- **Après un nouvel ajout**, la nouvelle conversation est distincte ; l'ancienne reste archivée jusqu'à sa suppression.

## Vérification

- **Tests sur appareil** (`LegacyContactsTest`) : mention dans la liste et dans la conversation ; suppression complète d'un ancien contact sans toucher un contact Olm ; refus pour un contact Olm et pour un fil sans contact.
- **Essai réel** (2026-12-05) sur l'app release, qui gardait un contact du 28 novembre :
  - la liste affiche « Ancien chiffrement » ;
  - la conversation reste lisible, avec le bandeau et « Conversation archivée » à la place de la saisie ;
  - « Supprimer » demande confirmation (annulée pour garder les données de test) ;
  - « Ajouter à nouveau » ouvre l'écran d'ajout ; la fiche ne propose plus la vérification.
- **Au passage** : dans une conversation archivée, une capture d'écran n'est plus signalée (le signalement ne pourrait pas partir) et « Supprimer pour tout le monde » disparaît.
