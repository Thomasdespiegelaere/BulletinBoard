# BulletinBoard

## todo
- [x] personen lijst toevoegen
- [x] auto en interactive client
- [x] timestamp
- [x] group chat
- [ ] meerdere server partities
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

## Docker setup mix network

You can build one single Docker image for the whole project and override the command: per container in docker-compose.yml.

1. Dockerfile (project root)
   ````
   FROM eclipse-temurin:21-jdk
   WORKDIR /app
   COPY src ./src
   RUN mkdir -p out && javac -d out src/shared/*.java src/server/*.java src/mix/*.java src/client/*.java
   ````
2. docker-compose.yml (project root)

Key points for Java RMI inside Docker:

* Always pass ``-Djava.rmi.server.hostname=<service-name>`` to server and every ``mix-*`` container so RMI stubs advertise the Docker DNS hostname instead of a container-internal IP.
* Pass a fixed objectPort (4th arg of MixMain, e.g. 1201) so RMI doesn't bind random ports.
* Use depends_on (and a small startup delay or retry on clients) so server and mix-1..3 bind their registries before client-1..20 look up their public keys.
* Mount ``src/client/channels.csv`` read-only into every client container so runAuto finds it at ``src/client/channels.csv``.

````
# yaml file
services:
  server:
    build: .
    hostname: server
    command: >
      java -Djava.rmi.server.hostname=server -cp out server.ServerMain 1099 100
    
  mix-1:
    build: .
    hostname: mix-1
    depends_on: [server]
    command: >
      java -Djava.rmi.server.hostname=mix-1 -cp out mix.MixMain mix-1 1101 200 1201
    
  mix-2:
    build: .
    hostname: mix-2
    depends_on: [server]
    command: >
      java -Djava.rmi.server.hostname=mix-2 -cp out mix.MixMain mix-2 1102 200 1202
    
  mix-3:
    build: .
    hostname: mix-3
    depends_on: [server]
    command: >
      java -Djava.rmi.server.hostname=mix-3 -cp out mix.MixMain mix-3 1103 200 1203
    
  client-1:
    build: .
    depends_on: [server, mix-1, mix-2, mix-3]
    volumes:
      - ./src/client/channels.csv:/app/src/client/channels.csv:ro
    command: >
      sh -c "sleep 3 && java -cp out client.ClientMain Auto client-1 
        server 1099 mix-1:1101,mix-2:1102,mix-3:1103"
  # Repeat client-2 .. client-20 (changing only the client-N ID)
````
3. Startup Checklist
   1. Run SetupGenerator once on your host to generate src/client/channels.csv for all 20 clients (with boardSize = 100 matching ServerMain).
   2. Run docker compose up --build.

## ideeën
- Twee id's en tags doorsturen per bericht om zo een gedropped bericht
  op te vangen zodat je het volgende kan opvragen
- Groeps chat door mee te sturen in het bericht hoeveel mensen het
  moeten opvragen en dan pas het bericht deleten wanneer de counter
  op nul staat (werkt niet server is nieuwsgierig)