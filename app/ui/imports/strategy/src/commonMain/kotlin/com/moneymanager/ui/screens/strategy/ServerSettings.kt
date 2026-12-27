package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.domain.model.rules.Api
import com.moneymanager.domain.model.rules.Challenge
import com.moneymanager.domain.model.rules.Connect
import com.moneymanager.domain.model.rules.Encoding
import com.moneymanager.domain.model.rules.ExchangeAuth
import com.moneymanager.domain.model.rules.JsonBody
import com.moneymanager.domain.model.rules.JwtAlgorithm
import com.moneymanager.domain.model.rules.JwtAuth
import com.moneymanager.domain.model.rules.Pace
import com.moneymanager.domain.model.rules.Placed
import com.moneymanager.domain.model.rules.Placement
import com.moneymanager.domain.model.rules.ServerTime
import com.moneymanager.domain.model.rules.SignAlgorithm
import com.moneymanager.domain.model.rules.SignAuth
import com.moneymanager.domain.model.rules.SignPart
import com.moneymanager.domain.model.rules.TokenAuth
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.PlaceKind
import com.moneymanager.presenter.strategy.ProofKind
import com.moneymanager.presenter.strategy.kind
import com.moneymanager.presenter.strategy.named
import com.moneymanager.presenter.strategy.of
import com.moneymanager.presenter.strategy.placed
import com.moneymanager.presenter.strategy.withApi
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextArea
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.TickBox

/** What a template can read, listed where one is typed. */
private const val SIGN_NAMES =
    "{@key} the key, {@nonce} a number that only grows, {@millis} and {@seconds} the time, {@method}, {@path}, {@query}, " +
        "{@body}, {@name} the request's name, {@params} its parameters sorted"

private const val JWT_NAMES = "{@key} the key, {@nonce}, {@seconds}, {@expires}, {@method}, {@path}, {@host}"

/** How to talk to the provider. None of it is about money, and none of it is a secret. */
@Composable
internal fun ServerSettings(
    state: EditorState,
    session: EditorSession,
    openConnection: (Long) -> Unit,
) {
    val api = state.draft?.api ?: return
    val problems = state.problems

    fun change(edit: Api.() -> Api) = session.change { it.withApi(edit) }

    TextInput(
        api.url,
        { typed -> change { copy(url = typed) } },
        "Address",
        error = problems.at("api.url"),
        placeholder = "https://api.bank.example",
    )
    Heading("Proof")
    OneOf("Who is asking is proven by", ProofKind.entries, api.auth.kind, { it.title }) { kind -> change { copy(auth = auth.of(kind)) } }
    problems.at("api.auth")?.let { Quiet(it) }
    api.auth.token?.let { token -> TokenForm(token) { change { copy(auth = auth.copy(token = it)) } } }
    api.auth.exchange?.let { exchange -> ExchangeForm(exchange) { change { copy(auth = auth.copy(exchange = it)) } } }
    api.auth.sign?.let { sign -> SignForm(sign) { change { copy(auth = auth.copy(sign = it)) } } }
    api.auth.jwt?.let { jwt -> JwtForm(jwt) { change { copy(auth = auth.copy(jwt = it)) } } }

    Heading("Pace")
    PaceForm(api.pace, problems.at("api.pace")) { change { copy(pace = it) } }

    Heading("Sending")
    TextPairs("Headers for every request", api.headers, "Add a header") { change { copy(headers = it) } }
    TickBox("Parameters go in a JSON body", api.json != null, { change { copy(json = if (it) JsonBody() else null) } })
    api.json?.let { body ->
        OptionalText(body.params, "Field of the body for parameters", { change { copy(json = JsonBody(it)) } })
    }
    TickBox("Parameters go in a form body", api.formParameters, { change { copy(formParameters = it) } })

    Heading("For the person")
    val connect = api.connect ?: Connect()

    fun said(changed: Connect) = change { copy(connect = changed.takeUnless { it == Connect() }) }
    OptionalText(connect.page, "Page where a key is made", { said(connect.copy(page = it)) })
    TextArea(
        connect.steps.joinToString("\n"),
        { typed -> said(connect.copy(steps = if (typed.isEmpty()) emptyList() else typed.split("\n"))) },
        "Steps, one on each line",
    )

    Heading("Connections")
    if (state.connections.isEmpty()) Quiet("No connection uses it. One is added in Set-up.")
    state.connections.forEach { LinkRow(it.name, onClick = { openConnection(it.id) }, says = it.says) }
}

@Composable
private fun TokenForm(
    token: TokenAuth,
    onChange: (TokenAuth) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        TextInput(token.secret, { onChange(token.copy(secret = it)) }, "Secret's name")
        TextInput(token.header, { onChange(token.copy(header = it)) }, "Header")
        TextInput(token.prefix, { onChange(token.copy(prefix = it)) }, "Prefix")
        val challenge = token.challenge
        TickBox("Sign what the server asks first", challenge != null, { onChange(token.copy(challenge = Challenge().takeIf { _ -> it })) })
        if (challenge != null) {
            TextInput(challenge.key, { onChange(token.copy(challenge = challenge.copy(key = it))) }, "Signing key's name")
            TextInput(challenge.header, { onChange(token.copy(challenge = challenge.copy(header = it))) }, "Header that asks")
            TextInput(
                challenge.signature,
                { onChange(token.copy(challenge = challenge.copy(signature = it))) },
                "Header of the signature",
            )
        }
    }
}

@Composable
private fun ExchangeForm(
    exchange: ExchangeAuth,
    onChange: (ExchangeAuth) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        TextInput(exchange.url, { onChange(exchange.copy(url = it)) }, "Address of the exchange")
        TextInput(exchange.id, { onChange(exchange.copy(id = it)) }, "Name of the id")
        TextInput(exchange.secret, { onChange(exchange.copy(secret = it)) }, "Name of the secret")
        TextPairs("Form fields", exchange.form, "Add a form field") { onChange(exchange.copy(form = it)) }
        TextInput(exchange.token, { onChange(exchange.copy(token = it)) }, "The token in the answer")
        TextInput(exchange.expires, { onChange(exchange.copy(expires = it)) }, "How long it lasts, in the answer")
    }
}

@Composable
private fun JwtForm(
    jwt: JwtAuth,
    onChange: (JwtAuth) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        OneOf("Algorithm", JwtAlgorithm.entries, jwt.algorithm, { it.name }) { onChange(jwt.copy(algorithm = it)) }
        TextInput(jwt.key, { onChange(jwt.copy(key = it)) }, "Name of the key")
        TextInput(jwt.secret, { onChange(jwt.copy(secret = it)) }, "Name of the secret")
        Quiet(JWT_NAMES)
        TextPairs("Header fields", jwt.header, "Add a header field") { onChange(jwt.copy(header = it)) }
        TextPairs("Claims", jwt.claims, "Add a claim") { onChange(jwt.copy(claims = it)) }
    }
}

@Composable
private fun SignForm(
    sign: SignAuth,
    onChange: (SignAuth) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        OneOf("Algorithm", SignAlgorithm.entries, sign.algorithm, { it.name }) { onChange(sign.copy(algorithm = it)) }
        TextInput(sign.key, { onChange(sign.copy(key = it)) }, "Name of the key")
        TextInput(sign.secret, { onChange(sign.copy(secret = it)) }, "Name of the secret")
        OneOf("The secret is written as", listOf(Encoding.TEXT, Encoding.BASE64), sign.secretIs, { it.name.lowercase() }) {
            onChange(sign.copy(secretIs = it))
        }
        Heading("What is signed, in order")
        Quiet(SIGN_NAMES)
        SignParts(sign.message) { onChange(sign.copy(message = it)) }
        OneOf("The signature is written as", listOf(Encoding.HEX, Encoding.BASE64), sign.encoding, { it.name.lowercase() }) {
            onChange(sign.copy(encoding = it))
        }
        Heading("Added before signing")
        sign.put.forEachIndexed { index, placed ->
            fun replaced(changed: Placed) = onChange(sign.copy(put = sign.put.mapIndexed { at, old -> if (at == index) changed else old }))
            Column(Modifier.padding(start = 12.dp)) {
                PlacementFields("Added ${index + 1}", placed.placement) { replaced(Placed(it.header, it.query, it.form, placed.value)) }
                TextInput(placed.value, { replaced(placed.copy(value = it)) }, "Added ${index + 1} value")
                TextAction(
                    PageAction("Remove added ${index + 1}") { onChange(sign.copy(put = sign.put.filterIndexed { at, _ -> at != index })) },
                )
            }
        }
        TextAction(
            PageAction("Add a value before signing") { onChange(sign.copy(put = sign.put + Placed(query = "", value = "{@millis}"))) },
        )
        Heading("Where the signature goes")
        PlacementFields("Signature", sign.signature) { onChange(sign.copy(signature = it)) }
        val clock = sign.serverTime
        TickBox("Use the server's clock", clock != null, {
            onChange(
                sign.copy(serverTime = if (it) ServerTime("/time", Value.Time(Value.Text("{time}"), listOf("milliseconds"))) else null),
            )
        })
        if (clock != null) {
            TextInput(clock.path, { onChange(sign.copy(serverTime = clock.copy(path = it))) }, "Path of the server's clock")
            CompositionLocalProvider(LocalEditing provides Editing(noun = "field")) {
                ValueEditor("Its time", clock.read, { onChange(sign.copy(serverTime = clock.copy(read = it))) })
            }
        }
    }
}

/** Text, or the SHA-256 of other parts, in the order that they are signed. */
@Composable
private fun SignParts(
    parts: List<SignPart>,
    onChange: (List<SignPart>) -> Unit,
) {
    parts.forEachIndexed { index, part ->
        fun replaced(changed: SignPart) = onChange(parts.mapIndexed { at, old -> if (at == index) changed else old })
        val remove = PageAction("Remove part ${index + 1}") { onChange(parts.filterIndexed { at, _ -> at != index }) }
        Column(Modifier.padding(start = 12.dp)) {
            when (part) {
                is SignPart.Text -> {
                    TextInput(part.template, { replaced(SignPart.Text(it)) }, "Part ${index + 1}")
                }

                is SignPart.Sha256 -> {
                    Quiet("Part ${index + 1}: the SHA-256 of")
                    SignParts(part.parts) { replaced(SignPart.Sha256(it)) }
                }
            }
            TextAction(remove)
        }
    }
    TextAction(PageAction("Add text to sign") { onChange(parts + SignPart.Text("")) })
    TextAction(PageAction("Add a hash of parts") { onChange(parts + SignPart.Sha256(listOf(SignPart.Text("")))) })
}

@Composable
private fun PlacementFields(
    label: String,
    placement: Placement,
    onChange: (Placement) -> Unit,
) {
    OneOf("$label goes in a", PlaceKind.entries, placement.kind, { it.title }) { onChange(placed(it, placement.named)) }
    TextInput(placement.named, { onChange(placed(placement.kind, it)) }, "$label name")
}

@Composable
private fun PaceForm(
    pace: Pace,
    error: String?,
    onChange: (Pace) -> Unit,
) {
    NumberInput(
        pace.every.takeIf { it != 0L },
        "Least time between requests, in milliseconds",
        { onChange(pace.copy(every = it ?: 0)) },
        placeholder = "None",
        error = error,
    )
    TextInput(
        pace.tooMany.joinToString(", "),
        { typed -> onChange(pace.copy(tooMany = typed.split(",").mapNotNull { it.trim().toIntOrNull() })) },
        "Answers that mean too many",
    )
    NumberInput(pace.wait, "Seconds to wait then, unless the server says", { onChange(pace.copy(wait = it ?: 0)) })
    NumberInput(pace.tries.toLong(), "How often to try", { onChange(pace.copy(tries = (it ?: 0).toInt())) })
}
