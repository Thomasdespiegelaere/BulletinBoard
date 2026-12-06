# BulletinBoard

## todo
- [x] personen lijst toevoegen
- [x] auto en interactive client
- [x] timestamp
- [x] group chat
- [x] meerdere server partities
- [ ] 2 tags en id's
- [ ] denial of service

## Onderzoek

### Mixed Network

Mix network maakt gebruik van proxy servers die berichten van meerdere zenders ontvangen 
en deze door elkaar shudden. Er wordt ook encapsulatie encryptie toegepast waarbij ieder bericht
wordt geincrypteerd met de publieke sleutel van de volgende proxy. Wanneer deze decrypted
kan hij het adres zien van de volgende proxy waar hij naar moet sturen. Elke node van het 
netwerk kent dus enkel de adressen van de vorige en volgende node. Ook kunnen er random berichten
worden toegevoegd om het nog moeilijker te maken. Ook kunnen er delays worden toegevoegd bijvoorbeeld
op basis van een treshold. De proxy zou in dat geval wachten tot hij bv. 100 berichten heeft 
ontvangen alvorens ze dan in random volgorde uit te sturen.

Bericht van A → B:

<code>K<sub>M</sub>{R1 || K<sub>AB</sub>{R0 || message || K<sub>M</sub>{S1 || A}, K<sub>x</sub>} || B}</code>

Antwoord van B → A:

<code>K<sub>M</sub>{S1 || A} || K<sub>x</sub>{S0 || response}</code>

Met: K<sub>M</sub> = de mix's publieke sleutel, R0/1 = random waardes
, A/B = adres A/B, S0/1 = random string en K<sub>x</sub> = one time sleutel.
In dit voorbeeld wordt er maar één mix gebruikt normaal zijn dit er meerdere aan elkaar geschakelt.

[wikipedia uitleg](https://en.wikipedia.org/wiki/Mix_network#How_it_works)

### Groupchat

Voor het implementeren van de groupchat hadden we enkele ideeën. Het eerste idee was om het
aantal mensen die in de groupchat zitten mee te geven aan de server een cell zou dan dit 
bevatten: <code>{m || idx || tag}<sub>AB</sub> || aantal}</code> Wanneer een gebruiker dan de id met
corresponderende tag zou opvragen, zal er één van het aantal worden afgetrokken. Wanneer
iedereen dan het bericht heeft opgehaald kan het bericht worden verwijderd. 
Dit heeft het probleem dat het de groep grootte lekt aan de server wat niet mag aangezien
de server nieuwsgierig is. 

Een tweede idee is om het aantal in de encrypted sectie te plaatsen.
Op deze manier kan de server er niet aan. Alleen heb je hier het probleem dat wanneer een andere
client dan het bericht opvraagt deze verwijderd wordt. Dan zou de client het bericht 
moeten decrypteren en vervolgens het bericht terugplaatsen op de server met het nieuwe aantal.
Dit zou niet werken omdat er hier meerdere problemen zijn. Het eerste probleem is dat
het onveilig zou zijn om het bericht weer met dezelfde tag en id op de server te plaatsen.
Dit zorgt er dan voor dat de andere clients niet meer weten waar ze het bericht kunnen ophalen
als de tag en id zijn veranderdt. Het tweede probleem doet zich voor als de client die
de message heeft opgevraagd crashed. Dit zorgt ervoor dat iedereen die message niet meer kan lezen.


Wat volgens ons het best is in beveilegings opzicht is dat de zender van het groepsbericht
dit bericht stuurt naar iedereen. Dit gebeurt dan via een apart kanaal van zender naar iedere 
afzonderlijke ontvanger. Aangezien je rechtstreeks stuurt naar iedere gebruiker moet je dan wel nog 
in de encrypted message een groep id plaatsen zodat je weet in welke groep het bericht geplaatst moet worden.
Dit is het veiligst en lekt niets van extra data naar de server. Maar dit zorgt natuurlijk wel voor minder 
efficientie aangezien er N berichten moeten geplaatst worden op het bulletinboard voor N users in de groep. 
Zolang de groepen dus relatief klein blijven is dit niet zo'n groot probleem.
Wanneer er grotere groepen zouden bestaan kan dit wel aanzienlijk performantie verlies op leveren.

### Redundancy

## Docker setup

``docker compose up --build``

In another terminal, you can watch traffic being distributed across all 3 partitions:

``docker compose logs -f server-1 server-2 server-3``

Or launch an interactive client connected to all 3 partitions through the mix network:

``docker compose run --rm manual-client``

## Kubernetes setup (kind)

Met deze handleiding kun je de volledige opstelling (**3 Bulletin Board partities**, **3 Poisson mix-nodes**, **20 automated clients** en **interactieve manual clients**) opstarten met **kind**.

Open een terminal in de rootmap van deze repo (`BulletinBoard/`).

### Stap 1: Maak het kind-cluster aan (eenmalig)
Maakt een cluster aan met 1 control-plane en 2 worker nodes (zie `kind-config.yaml`):
```bash
kind create cluster --name bulletinboard --config kind-config.yaml
```
Controleer of alle 3 nodes `Ready` zijn:
```bash
kubectl get nodes
```

### Stap 2: Bouw het Docker-image en laad het in kind
*(Herhaal deze 2 commando's telkens wanneer je Java-code aanpast.)*
```bash
docker build -t bulletinboard:latest .
kind load docker-image bulletinboard:latest --name bulletinboard
```

### Stap 3: Laad `src/client/channels.csv` in als Kubernetes ConfigMap
```bash
kubectl create configmap channels-csv --from-file=channels.csv=src/client/channels.csv --dry-run=client -o yaml | kubectl apply -f -
```

### Stap 4: Rol alle servers, mix-nodes en 20 automated clients uit
```bash
kubectl apply -f k8s/
```

### Stap 5: Controleer het cluster en bekijk de logs
Bekijk alle 26 pods en op welke worker-nodes ze draaien (wacht even tot alle `client-*` van `Init:0/1` naar `Running` springen):
```bash
kubectl get pods -o wide
```

Volg live de logs van alle 3 partitie-servers tegelijk:
```bash
kubectl logs -l role=bb-server -f --prefix
```

Volg live de logs van alle 3 mix-nodes tegelijk:
```bash
kubectl logs -l role=mix-node -f --prefix
```

Bekijk de logs van één automated client (bv. `client-0` komt overeen met `client-1` in `channels.csv`):
```bash
kubectl logs -f client-0
```

### Stap 6: Start interactieve manual clients (voor demo / testen)
Open 2 (of 3 voor group chat) aparte terminals en geef elke manual client een unieke pod-naam (`manual-alice`, `manual-bob`, `manual-charlie`):

Terminal 1 (Alice):
```bash
kubectl run manual-alice --rm -it --restart=Never --image=bulletinboard:latest --image-pull-policy=Never -- java -Xmx128m -cp out client.ClientMain Interactive alice "server-1:1099,server-2:1099,server-3:1099" 1099 "mix-1:1101,mix-2:1102,mix-3:1103"
```

Terminal 2 (Bob):
```bash
kubectl run manual-bob --rm -it --restart=Never --image=bulletinboard:latest --image-pull-policy=Never -- java -Xmx128m -cp out client.ClientMain Interactive bob "server-1:1099,server-2:1099,server-3:1099" 1099 "mix-1:1101,mix-2:1102,mix-3:1103"
```

In de CLI kun je nu testen met `new`, `join`, `chat`, `group new`, `group join`, `group chat` en afsluiten met `quit` (de tijdelijke pod wordt door `--rm` automatisch opgeruimd).

### Stap 7: Opruimen
Enkel de applicatie stoppen (het kind-cluster blijft actief voor snelle herstart):
```bash
kubectl delete -f k8s/
```

Het volledige kind-cluster verwijderen:
```bash
kind delete cluster --name bulletinboard
```

> **Tip na code-aanpassingen:** Voer opnieuw Stap 2 uit en herstart daarna de applicatie met `kubectl delete -f k8s/` gevolgd door `kubectl apply -f k8s/`.

## ideeën
- Twee id's en tags doorsturen per bericht om zo een gedropped bericht
  op te vangen zodat je het volgende kan opvragen
- Groeps chat door mee te sturen in het bericht hoeveel mensen het
  moeten opvragen en dan pas het bericht deleten wanneer de counter
  op nul staat (werkt niet server is nieuwsgierig)