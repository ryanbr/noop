# Pulse • Entraînement sur iPhone

La branche `pulse/ios-sport` ajoute le suivi sportif au fork iOS de NOOP. L’app et les widgets conservent leurs identifiants NOOP. Si une version de NOOP est déjà installée, sauvegarder les données avant toute mise à jour.

## Préparer l’iPhone

1. Dans [Actions](https://github.com/nonop-on-github/noop/actions), ouvrir le dernier résultat **Pulse iPhone** de la branche. Une compilation réussie dépose une archive **Pulse-iPhone** pendant sept jours. Décompresser l’archive et importer `Pulse.ipa` dans le gestionnaire de signature. Le paquet n’a pas de signature de distribution Apple.
2. **Conserver l’extension NOOPWidgets** lors de la signature. Sans cette extension, la Live Activity ne peut pas afficher la séance. Vérifier les autorisations d’activités en direct sous iOS et le réglage de fréquence cardiaque en direct dans NOOP. Voir aussi [Installation iOS](IOS.md).
3. Dans Live, sélectionner le bon modèle de bracelet et attendre les premières mesures. Pour le GPS, autoriser la localisation pendant l’utilisation et activer la position exacte. Le GPS vient de l’iPhone, qui doit rester avec le sportif.
4. Si besoin, importer le ZIP historique dans les sources de données de l’app. Ne jamais le joindre au dépôt, aux Actions ou aux tickets publics.

## Deux façons de garder une activité

**Avec parcours.** Ouvrir les entraînements, démarrer une séance et sélectionner un sport portant la mention GPS. Attendre la confirmation du premier point. La carte et la distance apparaissent à partir de deux points valides. La vitesse provient du GPS et l’allure est une moyenne calculée sur le temps actif. L’absence de vitesse exploitable donne un tiret. Masquer la carte ne coupe pas l’enregistrement.

**Après coup.** Activer la détection dans les entraînements. Après la synchronisation, vérifier les suggestions sur Aujourd’hui, choisir le sport puis confirmer. Le détecteur local cherche un effort soutenu dans les dernières 48 heures de fréquence cardiaque disponibles. Il peut manquer un effort court ou peu intense. Aucun trajet n’est reconstitué après coup.

## Écran verrouillé et Dynamic Island

Le menu **Objectif** fixe une durée indicative pour la séance en cours. L’atteindre ne termine pas la séance. La barre indique la progression du temps actif. La pause fige le chrono. Le mode compact affiche le temps et les BPM, un appui long affiche davantage de mesures sur les iPhone compatibles. Le rythme de rafraîchissement dépend d’iOS. Le bandeau cardio habituel peut rester visible après la fin de la séance.

Le bandeau peut révéler le type de sport, le cardio et des mesures de performance à une personne qui voit l’écran verrouillé. Il ne contient pas les coordonnées du parcours.

## Essai à effectuer sur appareil réel

- Commencer une marche de cinq minutes, choisir un objectif et garder le téléphone sur soi. Vérifier la carte et les BPM. Pour être conservée, une séance doit durer au moins une minute active et contenir au moins deux mesures cardio ou deux points GPS.
- Fermer la fiche sans terminer la séance, puis verrouiller le téléphone. Vérifier le temps, la distance et les BPM. Rouvrir la fiche et confirmer que le tracé a continué.
- Faire une pause à l’arrêt pendant 30 secondes, reprendre puis vérifier que le chrono a exclu la pause. Désactiver l’objectif et vérifier que la barre disparaît.
- Terminer et vérifier qu'une seule séance apparaît, avec son parcours, sa distance et ses mesures cardio. Vérifier la disparition des informations de séance du bandeau.
- Refaire un essai sans localisation, puis un autre sans bracelet. Le premier doit conserver le cardio seul, le second le trajet seul si les conditions minimales sont atteintes.
- Tester un sport en intérieur. Aucun ancien trajet ne doit réapparaître. Enfin, tester une séance sans démarrage manuel et contrôler les suggestions après synchronisation.

Les tests automatisés couvrent la demande de flux cardio, la fraîcheur des données, la vitesse, le filtrage temporel GPS et la réduction du tracé pour la carte. Les essais Bluetooth, les permissions et l’affichage système demandent un véritable iPhone.
