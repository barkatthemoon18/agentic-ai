package com.fuad.presentation.touch;

import com.fuad.assistant.skills.os.OsCommandSafetyGuard;
import com.fuad.pipeline.OsAction;
import com.fuad.presentation.tools.ToolsActionHandler;
import com.fuad.presentation.tools.ToolsActionRequest;

import java.util.Objects;
import java.util.regex.Pattern;

public final class TouchActionDispatcher implements TouchActionHandler {
    private static final int IGNORE_CASE = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern OPEN_PREFIX = Pattern.compile("^(?:abre|abrir)(?:\\h+|$)", IGNORE_CASE);
    private static final Pattern APPLICATION_NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\h._+()'’!\\-]+");
    private static final Pattern COMMAND_ARGUMENT = Pattern.compile(
            "(?:^|\\h)-|\\.(?:ps1|psm1|bat|cmd|sh|vbs|wsf)(?:\\h|$)", IGNORE_CASE);
    private static final Pattern UNSUPPORTED_INSTRUCTION = Pattern.compile(
            "(?:^|\\b(?:y|luego|despu[eé]s|entonces|and)\\h+)"
                    + "(?:abre|abrir|cierra|cerrar|enfoca|enfocar|mata|matar|det[eé]n|detener|termina|terminar"
                    + "|reinicia|reiniciar|apaga|apagar|ejecuta|ejecutar|corre|correr|lanza|lanzar"
                    + "|cambia|cambiar|modifica|modificar|configura|configurar|ajusta|ajustar"
                    + "|lista|listar|consulta|consultar|muestra|mostrar|busca|buscar|ver|estado\\h+del\\h+sistema"
                    + "|puedes|podr[ií]as|quiero|no\\h+(?:abre|abras|abrir)|(?:el\\h+|un\\h+)?(?:archivo|script|comando)"
                    + "|(?:add|clear|enable|disable|get|invoke|new|remove|set|start|stop)-[\\p{L}\\p{N}-]+"
                    + "|(?:shutdown|taskkill|ipconfig|whoami)(?:\\.exe)?|close|kill|run)(?=$|\\h)", IGNORE_CASE);

    private final ToolsActionHandler tools;
    private final OsCommandSafetyGuard safetyGuard;

    public TouchActionDispatcher(ToolsActionHandler tools, OsCommandSafetyGuard safetyGuard) {
        this.tools = Objects.requireNonNull(tools);
        this.safetyGuard = Objects.requireNonNull(safetyGuard);
    }

    @Override
    public boolean submit(TouchActionRequest request) {
        if (!(request instanceof TouchActionRequest.Query query)
                || query.context() != TouchActionRequest.QueryContext.SYSTEM) {
            return false;
        }

        String target = OPEN_PREFIX.matcher(query.text()).replaceFirst("").strip();
        if (!APPLICATION_NAME.matcher(target).matches()
                || target.codePoints().noneMatch(Character::isLetterOrDigit)
                || COMMAND_ARGUMENT.matcher(target).find()
                || UNSUPPORTED_INSTRUCTION.matcher(target).find()
                || !safetyGuard.canExecute(query.text())) {
            return false;
        }
        return tools.submit(new ToolsActionRequest(OsAction.OPEN_APPLICATION, target));
    }
}
