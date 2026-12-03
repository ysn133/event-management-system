# Assistant de planification

L’écran **Assistant IA** transforme un brief en brouillon éditable. Le backend
Événements lit le catalogue Salles et Prestataires via HTTP et ne transmet à l’IA
qu’une sélection de salles (nom, capacité, adresse et tarif) et de prestataires
(nom, type de service et tarif de référence), avec le brief. Il ne transmet pas
le JWT de l’utilisateur, les coordonnées des invités, ni les secrets internes.
Ne saisissez pas de données personnelles ou confidentielles dans le brief.

## Démarrage local

Depuis la racine, saisissez la clé du fournisseur choisi sans l’afficher dans
le terminal :

```bash
read -rsp 'DeepSeek API key: ' DEEPSEEK_API_KEY
printf '\n'
export DEEPSEEK_API_KEY
LOAD_DEMO_DATA=false ./scripts/run-local.sh
```

Pour OpenAI, utilisez `OPENAI_API_KEY`. Si les deux clés sont définies, les deux
fournisseurs sont proposés et DeepSeek est présélectionné. Il n’y a pas de bascule
automatique : changer de fournisseur renvoie le brief à ce fournisseur sur
demande explicite. Les modèles sont configurables avec `DEEPSEEK_PLANNER_MODEL`
et `OPENAI_PLANNER_MODEL`. Le démarrage applique la migration
`011_event_plans.sql`. Sous Docker Compose production, placez les clés retenues
dans le fichier privé `.env.production`, pas dans Git.

DeepSeek renvoie du JSON ; l’adaptateur OpenAI utilise Structured Outputs.
Le backend désérialise et contrôle les deux réponses. Une réponse refusée,
vide, tronquée ou illisible ne déclenche aucune action. Les montants convenus
des prestataires ne sont pas imposés par le modèle : le serveur préremplit le
brouillon à partir des estimations disponibles ou du tarif indicatif si le
prestataire est identifié. Sans date de prestation distincte, il propose le
début de l’événement. L’organisateur peut modifier les valeurs proposées ;
seul le montant qu’il approuve peut devenir un engagement. Le champ **Budget
maximum (MAD)** prime sur le brief ; sinon, un plafond explicite et non ambigu
dans le texte est repris quand il peut être extrait. Sans montant fourni,
l’organisateur revoit le budget indicatif. Si l’IA ne chiffre pas le budget
et que le brief n’impose aucun montant, le serveur propose les coûts identifiés
majorés de 10 %. Si la salle manque ou est inadaptée, le serveur peut sélectionner
une salle du catalogue qui respecte le lieu et l’effectif. Il ne déplace pas
un événement dans une autre ville sans que le brief laisse le lieu libre.
Le fournisseur IA reçoit le prix
de chaque salle et, si le plafond est connu, le montant restant après ce prix.
Les tarifs du catalogue Prestataires servent uniquement de repères.
Les achats courants et prestations hors catalogue sont proposés dans
**Dépenses prévues**, avec montant, catégorie et date (par défaut celle de
l’événement). Ils comptent dans la prévision et le contrôle du plafond.
L’organisateur peut ajuster ces postes avant approbation. Une estimation
manquante doit être renseignée ou retirée du plan avant l’approbation.
Pour les plans anciens, ces frais restent à saisir séparément.
Le serveur recalcule les engagements proposés. Si le plafond est dépassé et
qu’il reste assez de temps pour une seconde requête, il demande une seule
alternative sans supprimer de prestation ni réduire l’estimation à prestataire
inchangé. À défaut, le plan affiche le détail de l’écart pour révision manuelle.
Dans le MVP, une salle est réservée sur le
créneau de l’événement, avec éventuelle vérification de capacité ; la recherche
de catalogue ne garantit pas la disponibilité du créneau.

## Approbation et exécution

Les routes de l’assistant sont sous `/api/evenements/plans`, avec JWT. Les plans sont
privés à leur créateur. L’organisateur utilisé pour créer l’événement correspond
à la configuration de l’application (`PLANNER_ORGANIZER_ID`, 1 par défaut),
indépendamment de l’identifiant Auth.

Le backend construit lui-même les appels autorisés : **événement → budget →
salle (facultative) → contrats confirmés → dépenses prévues**. Aucun endpoint, code ou SQL proposé
par le modèle ne peut être exécuté. Chaque modification invalide l’approbation.
Un appel d’exécution applique au plus une étape et enregistre l’identifiant
retourné ; l’interface enchaîne les étapes d’un plan approuvé. Les services
existants gardent leurs contrôles métier et propagent leurs engagements à Budget.

Le service Événements crée chaque dépense par `POST /api/budgets/{id}/depenses`
avec le JWT et une clé d’idempotence stable. Le statut `PREVUE` ne marque pas
la dépense comme engagée ou payée. Les engagements de la salle et des contrats
restent gérés par leurs intégrations existantes. Budget enregistre la référence
dans la même transaction que la dépense (migration `012_expense_create_idempotency.sql`).
Déployer Budget avec cette migration avant de mettre en service cet exécuteur.

Si une demande est rejetée sans effet, les étapes terminées sont conservées et
les suivantes peuvent être corrigées puis approuvées. Si l’issue est inconnue
(panne après l’envoi, demande source déjà en attente), le plan bloque la relance
sauf pour une dépense prévue : l’utilisateur peut réessayer la même étape avec
la même référence. Pour les autres étapes, vérifiez la création et la synchronisation
dans le service avant d’agir. Les
écritures ne sont pas une transaction distribuée. L’assistant ne crée ni invités
ni envois d’invitations.
