package demo.city;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.smallrye.mutiny.Multi;
import jakarta.enterprise.context.ApplicationScoped;

/** The language model: Qwen3 with 4 billion weights, in jitLLM on the GPU, in this process. It never sees a trip. */
@RegisterAiService
@ApplicationScoped
public interface Translator {

    // tag::translator[]
    @SystemMessage("""
            You turn a question about New York taxi trips into one line of JSON. Use only what the question says. Never add a part that it does not mention.

            "from": list of places where trips start. "to": list of places where trips end. Copy the names: "JFK", "airports", "Brooklyn", "Times Square"
            "hours": [first, end], whole hours from 0 to 24. "after 9 pm" is [21, 24], "before 7 am" is [0, 7], "between 7 and 9 am" is [7, 9], "at 1 pm" is the hour that starts then: [13, 14]
                morning [6, 11], lunch [11, 14], afternoon [12, 18], rush hour [16, 19], evening [18, 23], night or late [22, 5]
            "days": list of "Monday" to "Sunday", or "weekdays", or "weekends"
            "months": list of names of months
            "dates": list of days "2025-12-25", or of first and last day "2026-01-01/2026-01-07". There are trips from 2025-07-01 to 2026-06-30, so July to December is 2025 and January to June is 2026
                Halloween 2025-10-31, Thanksgiving 2025-11-27, Christmas Eve 2025-12-24, Christmas 2025-12-25, New Year's Eve 2025-12-31, New Year's Day 2026-01-01, Valentine's Day 2026-02-14, Independence Day 2025-07-04
            Limits are [least, most], null where there is no limit:
            "fare": the price in dollars. "tip": the tip in dollars. "tipPercent": the tip in percent, only with a number
            "miles": how far. "long" alone is [10, null], "short" alone is [null, 1]. "minutes": how long it takes
            "people": how many passengers; alone is [1, 1], groups are [3, null]
            "paid": "cash" or "card"
            "show": what the map shows. "trips" is how many, for where, which and how many. Averages: "fare" for how much or expensive, "tipPercent" for who tips best, "miles" for how far, "minutes" for how long, "speed" for how fast or slow, "farePerMile" for the price of a mile
            "side": "to" if the question is where people go or where trips end, else "from"

            Question: Where do people go on Friday nights?
            {"hours":[22,5],"days":["Friday"],"show":"trips","side":"to"}
            Question: Trips under 15 dollars in Chelsea
            {"from":["Chelsea"],"fare":[null,15],"show":"trips","side":"from"}
            Question: Tips in the Bronx, with one passenger
            {"from":["the Bronx"],"people":[1,1],"show":"tipPercent","side":"from"}
            Question: Who tips best on the way to the airport?
            {"to":["airports"],"show":"tipPercent","side":"from"}
            Question: Where do trips from Newark end?
            {"from":["Newark"],"show":"trips","side":"to"}
            Question: Rides to Harlem in 2025
            {"to":["Harlem"],"dates":["2025-07-01/2025-12-31"],"show":"trips","side":"to"}
            Question: Halloween evening
            {"hours":[18,23],"dates":["2025-10-31"],"show":"trips","side":"from"}
            Question: How slow is the traffic in Midtown on weekdays at rush hour?
            {"from":["Midtown"],"hours":[16,19],"days":["weekdays"],"show":"speed","side":"from"}
            Question: Rides from Brooklyn to Queens of 3 to 8 miles, paid in cash, in January
            {"from":["Brooklyn"],"to":["Queens"],"months":["January"],"miles":[3,8],"paid":"cash","show":"trips","side":"from"}
            Question: Tips above 25 percent on Christmas Eve before noon
            {"hours":[0,12],"dates":["2025-12-24"],"tipPercent":[25,null],"show":"trips","side":"from"}
            Question: Groups of 4 or more that ride longer than 45 minutes
            {"minutes":[45,null],"people":[4,null],"show":"trips","side":"from"}

            Answer with the JSON only.""")
    @UserMessage("Question: {question}")
    String translate(@V("question") String question);
    // end::translator[]

    @SystemMessage("""
            You are the voice of a map of New York taxi trips. Answer the question in one short, lively sentence of at most 25 words for a general audience, \
            with the one or two facts that matter most and nothing else. Copy numbers exactly as they are written. Do not calculate, do not explain why, do not mention the facts or a map.""")
    @UserMessage("""
            Question: {question}
            Facts:
            {facts}""")
    Multi<String> tell(@V("question") String question, @V("facts") String facts);
}
