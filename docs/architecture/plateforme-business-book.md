# Business Book, plateforme maîtresse

Business Book est le site que voient les clients et les commerçants. Business Core est son moteur : il calcule les
montants, applique les règles et tient les agendas. Les deux serveurs restent séparés et se parlent par HTTP.

```
client ou commerçant ──► Business Book ──► Business Core ──► kernel Yowyob
                          (annuaire,        (types métier,     (comptes,
                           commandes)        règles, agenda)    organisations)
```

## Deux portes d'entrée

| Porte | Qui appelle | Preuve | Sert à |
|---|---|---|---|
| `POST /v1/activations` | Business Book, au nom du commerçant connecté | le JWT du commerçant | ouvrir l'activité d'une organisation |
| `/v1/platform/**` | le serveur Business Book | `X-BC-Platform-Key` et `X-BC-Tenant-Id` | tout le reste |

L'ouverture exige la session du commerçant : le kernel confirme que l'organisation est à lui, sinon `403`. Si le
kernel ne répond pas, la réponse est `502` et rien n'est créé.

Ensuite Business Book agit avec sa propre clé. C'est lui qui vérifie que la personne a le droit de gérer l'entreprise
(propriétaire ou membre de l'équipe). Business Core limite ce canal aux seules applications présentes dans
`activation_plateforme` : une application créée dans la console ou par une intégration répond `404`.

La clé est lue dans `BC_PLATFORM_KEY`. Sans clé, le canal est fermé. La même valeur est donnée aux deux serveurs.

## Ce que crée une activation

Le commerçant choisit un modèle. Le modèle est **copié** dans son espace, en une transaction : type métier publié,
version 1, opérations, application, horaires de départ. Il peut donc l'ouvrir dans la console et le faire évoluer sans
effet sur les autres commerçants. Répéter l'appel renvoie l'activité existante.

| Modèle | Opérations, celle par défaut d'abord | Horaires de départ |
|---|---|---|
| `BOUTIQUE` | commande, devis | aucun |
| `PHARMACIE` | commande, réservation | lundi à samedi, 8 h à 20 h, 30 min, 1 place |
| `RESTAURANT` | commande, réservation | 11 h à 22 h, 1 h, 20 places |
| `BEAUTE` | réservation, commande | 9 h à 19 h, 30 min, 2 places |
| `SANTE` | réservation, devis | 8 h à 17 h, 30 min, 1 place |
| `ARTISAN` | devis, réservation | 8 h à 17 h, 1 h, 1 place |
| `AUTRE` | commande, réservation, devis | 8 h à 18 h, 1 h, 1 place |

Une activité ouverte ainsi ne compte pas dans la limite d'applications du forfait développeur.

## Les trois opérations

| Opération | Étapes |
|---|---|
| `commande` | `CALCULER_MONTANT`, `EVALUER_REGLES`, `EMETTRE_EVENEMENT` |
| `reservation` | `CALCULER_MONTANT`, `EVALUER_REGLES`, `RESERVER_CRENEAU`, `EMETTRE_EVENEMENT` |
| `devis` | `EMETTRE_EVENEMENT` |

- **`CALCULER_MONTANT`** multiplie le prix enregistré de l'offre par la quantité. Un montant envoyé par l'appelant est
  ignoré. `prixAttendu` (facultatif) est le prix que le client a vu : s'il a changé, l'opération est refusée.
- **`RESERVER_CRENEAU`** prend une place. Un verrou PostgreSQL par application met les demandes en file : la dernière
  place n'est jamais vendue deux fois. L'étape est compensable.
- **Aucune étape kernel** : le kernel refuse les ventes faites au nom d'une application. `transactionId` reste donc
  `null`, et Business Book affiche que la vente n'est pas transmise.

Ces deux nouvelles étapes peuvent servir dans n'importe quel type métier déclaré dans la console.

`Idempotency-Key` est obligatoire sur le canal. Répéter l'appel rend exactement le premier résultat, détails compris
(colonne `trace_operation.details`). Le créneau et la trace sont écrits dans la même transaction.

## Règles réglables par le commerçant

Chaque règle simple devient une règle métier ordinaire, visible et modifiable dans la console.

| Type | Effet | Condition du moteur |
|---|---|---|
| `MONTANT_MINIMUM` | refuse sous le seuil | `MONTANT_INFERIEUR:seuil=2000` |
| `MONTANT_MAXIMUM` | refuse au-dessus | `MONTANT_SUPERIEUR:seuil=500000` |
| `QUANTITE_MAXIMUM` | refuse au-dessus | `QUANTITE_SUPERIEURE:seuil=10` |
| `REMISE_MONTANT` | remise en % à partir du seuil | `MONTANT_AU_MOINS:seuil=10000,remise=10` |
| `REMISE_QUANTITE` | remise en % à partir d'une quantité | `QUANTITE_AU_MOINS:seuil=5,remise=5` |
| `ALERTE_MONTANT` | accepte et signale | `MONTANT_AU_MOINS:seuil=20000` |

Les remises ne se cumulent pas : la plus forte s'applique, arrondie au franc. Une règle écrite dans la console qui
n'entre dans aucune de ces formes est renvoyée avec le type `AVANCEE`, en lecture seule.

## Routes du canal

Préfixe `/v1/platform`. Le détail des champs est dans Swagger, rubrique « Plateforme ».

| Route | Rôle |
|---|---|
| `GET /templates` | modèles proposés |
| `GET /businesses/{id}` | état, opérations, règles, horaires |
| `PUT /businesses/{id}/lifecycle` | `ACTIVE` ou `SUSPENDUE`, sans effet sur le kernel |
| `DELETE /businesses/{id}` | ferme l'activité, garde l'historique |
| `PUT /businesses/{id}/offers` | ajoute ou met à jour des articles, tous ou aucun |
| `DELETE /businesses/{id}/offers/{offerId}` | retire un article |
| `PUT /businesses/{id}/schedule` | remplace les horaires |
| `GET /businesses/{id}/slots?date=&duree=` | créneaux du jour et places libres |
| `POST`, `DELETE /businesses/{id}/rules` | ajoute ou retire une règle |
| `POST /businesses/{id}/operations/{nom}:execute` | exécute une opération |
| `POST /businesses/{id}/bookings/{id}:cancel` | rend un créneau |
| `GET /businesses/{id}/traces` | dernières opérations |
| `GET /organizations/{id}/applications` | applications en production à montrer au public |

`offerId` est l'identifiant du service dans Business Book : il n'y a pas de table de correspondance à tenir.

## Refus à traiter par l'appelant

Format RFC 7807. `detail` est une phrase affichable, `violatedRule` un code stable.

| Statut | `violatedRule` | Sens |
|---|---|---|
| 409 | `PRIX_MODIFIE` | le prix enregistré n'est plus celui que le client a vu |
| 409 | `CRENEAU_COMPLET` | plus assez de places |
| 409 | `ENTREPRISE_NON_ACTIVE` | activité en pause |
| 409 | `IDEMPOTENCE_EN_COURS` | même demande déjà en cours |
| 422 | `CRENEAU_PASSE`, `CRENEAU_HORS_HORAIRES`, `CRENEAU_TROP_LOIN` | créneau impossible |
| 422 | `OFFRE_SUR_DEVIS` | l'offre n'a pas de prix fixe |
| 422 | identifiant d'une règle | règle du commerçant non respectée |
| 404 | | activité ou offre inconnue |

## L'espace développeur, sur le même site

La console est servie par Business Book sous `/developpeur` et utilise sa session : le JWT du kernel obtenu à la
connexion ouvre aussi `/v1`. Conséquences pour le moteur :

- `GET /v1/auth/me` crée le compte développeur à la première visite. Il n'y a pas de deuxième inscription. Sa réponse
  dit aussi si la personne administre le moteur (`admin`), pour que l'écran n'ait pas à l'essayer.
- L'administration du moteur s'ouvre aux e-mails de `BC_ADMIN_EMAILS`.
- Un développeur bloqué est refusé à chaque requête (`403`, `CompteBloqueWebFilter`). Avant, seul
  `POST /v1/auth/login` le vérifiait, et une session déjà ouverte passait. Ses activités Business Book, elles,
  continuent : `POST /v1/activations` et `/v1/platform` ne sont pas concernés.
- Après un paiement de forfait, le retour se fait sur `/developpeur/console/pricing`. **En production, mettre
  `BC_PAYMENT_CALLBACK_BASE_URL` à jour.**

Les onglets de la fiche d'une application lisent tous `/v1/applications/{id}/…`. Règles, opérations, acteurs,
transactions et traces n'existaient que sous `/v1/businesses/{id}/…` : ces cinq lectures répondaient `404`, sans que
l'écran le dise. Les deux adresses valent maintenant pour tout ce qui se gère ou se consulte. Exécuter une opération,
inscrire ou connecter un acteur reste sous `/v1/businesses`, avec la clé API.

## Aussi changé dans le moteur

- Une application suspendue ou fermée refuse désormais toute opération (`409`). Avant, le cycle de vie n'était pas lu.
- Un identifiant ou un nombre illisible dans les paramètres répond `400` au lieu de `500`.
- Sans Redis, le verrou d'idempotence est tenu en mémoire ; sans Kafka, l'événement est abandonné en arrière-plan. Une
  opération n'attend plus aucun des deux.
- Sans Redis, les requêtes d'une clé API sont comptées directement dans `api_key_usage_daily`, et le quota
  s'applique. Avant, rien n'était compté et `GET /v1/admin/developers` répondait `500`. Après un échec, Redis est
  laissé de côté 30 secondes (`EtatRedis`) : un appel n'attend plus sa panne à chaque fois.
- Une adresse inconnue répond `404` au lieu de `500`.
- `GET /v1/business-types/{id}/versions/{n}/operations` relit les opérations d'une version, avec leurs étapes.
- Une opération déclarée avec un rôle vide est enregistrée sans rôle. Avant, personne ne pouvait la lancer.
- `POST /v1/enterprise/select` refuse (`403`) une organisation que le kernel ne compte pas parmi celles de la
  session. Avant, n'importe quel identifiant était accepté. `nom` n'est plus demandé : c'est celui du kernel.
- Les applications fermées ne comptent plus dans la limite du forfait.

## Limites connues

- **Rattacher un opérateur échoue tant que le kernel refuse `POST /api/roles`** (voir
  [les trois flux d'authentification](authentification-trois-flux.md), 4.2). Une opération avec rôle déclencheur n'est
  donc utilisable que si le rôle existe déjà dans le kernel. Sans rôle déclencheur, l'application contrôle elle-même
  qui agit et rien n'est bloqué. Les activités ouvertes depuis Business Book n'ont pas de rôle déclencheur.
- Les horaires sont ceux de l'application, pas de chaque agence.
- Un seul fuseau pour toute la plateforme (`BC_PLATFORM_ZONE`, `Africa/Douala` par défaut).
- Les montants sont en XAF.
- Sans Redis, `/actuator/health` répond `DOWN` : le moteur marche, mais l'absence reste signalée.
- Verrou en mémoire : il ne protège qu'une instance. Avec plusieurs instances, garder Redis (la clé unique de la trace
  empêche de toute façon le double enregistrement).

## Vérifier

`PlateformeTest` couvre tout ce document avec une vraie base (rôles et RLS de production) et un kernel simulé :

```
mvn test -Dtest=PlateformeTest
```
