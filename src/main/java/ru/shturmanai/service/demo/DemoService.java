package ru.shturmanai.service.demo;

import org.springframework.stereotype.Service;
import ru.shturmanai.exception.BadRequestException;
import ru.shturmanai.exception.ConflictException;
import ru.shturmanai.exception.NotFoundException;

import java.util.*;
import java.util.regex.Pattern;
import static ru.shturmanai.service.demo.DemoModels.*;
import static ru.shturmanai.service.demo.DemoCatalog.*;

/**
 * Изолированный симулятор без репозиториев, JWT, квот, очереди и клиентов внешних API.
 * Состояние целиком возвращается браузеру, между запросами на сервере ничего не сохраняется.
 */
@Service
public class DemoService {
    private static final String MAP_MODE="SCHEMATIC";
    private static final Pattern MONEY=Pattern.compile("(?:бюджет|лимит|budget)\\s*(?:(?:до|to|is|равен|составляет)\\s*)?[:=]?\\s*(-?[0-9]+(?:[ \\u00a0][0-9]{3})*(?:[.,][0-9]+)?)(?![0-9])");
    private static final Pattern DAY=Pattern.compile("(?:день|day)\\s*([0-9]+)|([0-9]+)\\s*(?:день|day)");

    public Catalog catalog(boolean enabled) {
        return new Catalog(true,NOTICE,MAP_MODE,enabled?cards():List.of(),enabled);
    }

    private static List<Card> cards() {return ALL.stream().map(Template::card).toList();}
    private static Template find(String id) {
        return ALL.stream().filter(t->t.card().id().equals(id)).findFirst()
                .orElseThrow(()->new NotFoundException("Демонстрационная поездка не найдена"));
    }

    public View open(String templateId) {
        var t=find(templateId);
        return render(new Session(t,initial(t)), "Выбери место для замены, измени бюджет или попробуй сценарий дождя.",null,List.of());
    }

    private static State initial(Template t) {
        return new State(t.card().id(),t.card().defaultBudgetRub(),List.of(),List.of(),List.of(),List.of(),null);
    }

    private static BadRequestException bad(String message) {return new BadRequestException(message);}

    // Все множества ограничены серверными слотами и приводятся к порядку шаблона.
    private static LinkedHashSet<String> checked(List<String> values,Set<String> allowed) {
        if(values==null || values.size()>MAX_POINTS) throw bad("Некорректное состояние деморежима");
        var result=new LinkedHashSet<String>();
        for(String id:values) if(id==null || !allowed.contains(id) || !result.add(id))
            throw bad("Неизвестный или повторяющийся ID демонстрационного места");
        return result;
    }

    private static final class Session {
        final Template template;
        final Map<String,Slot> slots=new LinkedHashMap<>();
        final Set<String> replaced,removed,visited,pinned;
        int budget;
        Integer rainDay;
        Session(Template template,State state) {
            this.template=template;
            if(state.budgetRub()==null || state.budgetRub()<0 || state.budgetRub()>MAX_BUDGET)
                throw bad("Бюджет деморежима: от 0 до 1000000 рублей");
            for(var slot:template.slots()) slots.put(slot.id(),slot);
            budget=state.budgetRub();rainDay=state.rainDay();
            if(rainDay!=null) requireDay(rainDay);
            replaced=checked(state.replaced(),slots.keySet());removed=checked(state.removed(),slots.keySet());
            visited=checked(state.visited(),slots.keySet());pinned=checked(state.pinned(),slots.keySet());
            if(!Collections.disjoint(removed,visited) || !Collections.disjoint(removed,pinned))
                throw bad("Удалённое место нельзя отметить посещённым или закреплённым");
        }
        State state() {
            return new State(template.card().id(),budget,ordered(replaced),ordered(removed),ordered(visited),ordered(pinned),rainDay);
        }
        private List<String> ordered(Set<String> values) {return slots.keySet().stream().filter(values::contains).toList();}
        void requireDay(Integer day) {
            if(day==null || day<1 || day>template.days().size()) throw bad("День вне демонстрационной поездки");
        }
        Slot slot(String id) {
            var slot=slots.get(id);
            if(slot==null) throw bad("Место не входит в выбранную демонстрационную поездку");
            return slot;
        }
        Place place(Slot slot) {return replaced.contains(slot.id())?slot.alternative():slot.main();}
        boolean protectedPoint(String id) {return visited.contains(id) || pinned.contains(id);}
        void requireVisible(String id) {
            if(removed.contains(id)) throw new ConflictException("Сначала восстанови место");
        }
        void requireMutable(String id) {
            requireVisible(id);
            if(protectedPoint(id)) throw new ConflictException("Закреплённое или посещённое место защищено от изменения");
        }
    }

    private static Session session(State state) {
        if(state==null || state.templateId()==null) throw bad("Выбери демонстрационную поездку");
        return new Session(find(state.templateId()),state);
    }

    public View act(Command command) {
        if(command==null || command.action()==null) throw bad("Укажи действие");
        var s=session(command.state());
        var action=command.action();String id=command.pointId();
        boolean pointAction=switch(action) {
            case REPLACE_POINT,REMOVE_POINT,RESTORE_POINT,MARK_VISITED,UNMARK_VISITED,PIN_POINT,UNPIN_POINT -> true;
            default -> false;
        };
        boolean dayAction=action==Action.RAIN_PREVIEW || action==Action.RAIN_APPLY;
        if(pointAction!=(id!=null) || dayAction!=(command.dayNumber()!=null)
                || (action==Action.SET_BUDGET)!=(command.budgetRub()!=null))
            throw bad("Параметры не соответствуют выбранному действию");
        if(pointAction) s.slot(id);
        if(dayAction) s.requireDay(command.dayNumber());

        String message;
        RainPreview preview=null;
        List<Suggestion> suggestions=List.of();
        switch(action) {
            case SET_BUDGET -> {
                if(command.budgetRub()<0 || command.budgetRub()>MAX_BUDGET) throw bad("Бюджет от 0 до 1000000 рублей");
                s.budget=command.budgetRub();message="Демонстрационный лимит бюджета изменён.";
            }
            case REPLACE_POINT -> {
                s.requireMutable(id);
                if(!s.replaced.add(id)) s.replaced.remove(id);
                message="Место заменено. Время остановки сохранено, условные расходы пересчитаны.";
            }
            case REMOVE_POINT -> {
                if(!s.removed.contains(id)) {s.requireMutable(id);s.removed.add(id);}
                message="Место удалено из плана. Его время осталось свободным.";
            }
            case RESTORE_POINT -> {s.removed.remove(id);message="Место восстановлено.";}
            case MARK_VISITED -> {s.requireVisible(id);s.visited.add(id);message="Место отмечено посещённым.";}
            case UNMARK_VISITED -> {s.visited.remove(id);message="Отметка посещения снята.";}
            case PIN_POINT -> {s.requireVisible(id);s.pinned.add(id);message="Место закреплено.";}
            case UNPIN_POINT -> {s.pinned.remove(id);message="Закрепление снято.";}
            case RAIN_PREVIEW -> {
                preview=rain(s,command.dayNumber());
                message="Это условный дождь. Проверь предложенные изменения; маршрут пока не изменён.";
                suggestions=List.of(new Suggestion(Action.RAIN_APPLY,null,command.dayNumber(),null,"Подтвердить перестроение"));
            }
            case RAIN_APPLY -> {
                preview=rain(s,command.dayNumber());
                for(var change:preview.changes()) s.replaced.add(change.pointId());
                s.rainDay=command.dayNumber();
                message="Демонстрационный дождь применён. Посещённые и закреплённые места сохранены.";
            }
            case RESET -> {return open(s.template.card().id());}
            default -> throw bad("Неизвестное действие");
        }
        return render(s,message,preview,suggestions);
    }

    private static Budget budget(Session s) {
        int visit=0,food=0,transport=0;
        for(var slot:s.slots.values()) if(!s.removed.contains(slot.id())) {
            int amount=s.place(slot).costRub();
            if(slot.kind()==Kind.FOOD) food+=amount;else visit+=amount;
            transport+=slot.transferRub();
        }
        int planned=visit+food+transport;
        return new Budget("RUB",s.budget,planned,visit,food,transport,s.budget-planned,planned>s.budget,"DEMO_ESTIMATE");
    }

    private static RainPreview rain(Session s,int day) {
        s.requireDay(day);
        List<Change> changes=new ArrayList<>();List<String> protectedIds=new ArrayList<>();
        int before=budget(s).plannedRub(),after=before;
        for(var slot:s.template.days().get(day-1).slots()) {
            String id=slot.id();
            if(s.removed.contains(id) || s.place(slot).indoor()) continue;
            if(s.protectedPoint(id)) {protectedIds.add(id);continue;}
            if(!slot.alternative().indoor()) continue;
            changes.add(new Change(id,s.place(slot).name(),slot.alternative().name(),s.place(slot).costRub(),slot.alternative().costRub()));
            after+=slot.alternative().costRub()-s.place(slot).costRub();
        }
        return new RainPreview(day,List.copyOf(changes),List.copyOf(protectedIds),before,after);
    }

    private static View render(Session s,String message,RainPreview preview,List<Suggestion> suggestions) {
        var days=s.template.days().stream().map(d->new Day(d.number(),d.title(),
                Objects.equals(s.rainDay,d.number())?Weather.SIMULATED_RAIN:Weather.SIMULATED_CLEAR,
                d.slots().stream().map(slot->{
                    String id=slot.id();var place=s.place(slot);boolean replaced=s.replaced.contains(id);
                    var other=replaced?slot.main():slot.alternative();
                    return new Point(id,slot.kind(),place.name(),place.description(),slot.start(),slot.end(),
                            slot.x(),slot.y(),place.indoor(),place.costRub(),slot.transferMinutes(),slot.transferRub(),
                            slot.transport(),replaced,s.removed.contains(id),s.visited.contains(id),s.pinned.contains(id),
                            other.name(),other.costRub());
                }).toList())).toList();
        return new View(true,NOTICE,MAP_MODE,s.template.card(),s.state(),days,budget(s),message,preview,List.copyOf(suggestions));
    }

    // Детерминированная имитация ИИ: сообщения не отправляются за пределы процесса и не сохраняются.
    public ChatResult chat(Chat request) {
        if(request==null || request.message()==null || request.message().isBlank() || request.message().length()>300)
            throw bad("Сообщение деморежима: от 1 до 300 символов");
        String text=normalize(request.message());
        Session s=request.state()==null?null:session(request.state());
        var matches=ALL.stream().filter(t->mentionsCity(text,t.card().id())).toList();
        boolean create=has(text,"создай","составь","новый маршрут","построй маршрут","create","plan a trip");
        if(s==null || create) {
            if(matches.size()==1) {
                var view=open(matches.getFirst().card().id());
                return chatResult("Готов демонстрационный маршрут. Реальная генерация не запускалась.",view);
            }
            return chatResult("Выбери один из пяти подготовленных городов. Другие направления в деморежиме не генерируются.",
                    s==null?null:render(s,"Выбери демонстрационный город.",null,List.of()));
        }

        if(has(text,"дожд","погод","rain","weather")) {
            int day=1;var matcher=DAY.matcher(text);
            if(matcher.find()) {
                try {day=Integer.parseInt(matcher.group(1)!=null?matcher.group(1):matcher.group(2));}
                catch(NumberFormatException e) {day=0;}
            }
            if(day<1 || day>s.template.days().size())
                return chatResult("Выбери существующий день поездки.",render(s,"Сценарий дождя не изменён.",null,List.of()));
            return chatResult("Подготовил условное перестроение на случай дождя.",act(new Command(s.state(),Action.RAIN_PREVIEW,null,day,null)));
        }
        if(has(text,"бюджет","budget","лимит")) {
            var matcher=MONEY.matcher(text);
            if(matcher.find()) {
                try {
                    int value=Integer.parseInt(matcher.group(1).replace(" ","").replace("\u00a0",""));
                    if(value>=0 && value<=MAX_BUDGET) {
                        var suggestion=new Suggestion(Action.SET_BUDGET,null,null,value,"Установить бюджет "+value+" ₽");
                        return chatResult("Подтверди новый лимит на всю группу.",render(s,"Лимит ещё не изменён.",null,List.of(suggestion)));
                    }
                } catch(NumberFormatException ignored) {}
                return chatResult("Укажи целую сумму от 0 до 1000000 рублей.",render(s,"Бюджет не изменён.",null,List.of()));
            }
            if(!has(text,"дешев","эконом","сниз","сократ","cheaper","save"))
                return chatResult("Плановые расходы: "+budget(s).plannedRub()+" ₽, лимит: "+s.budget+" ₽.",
                        render(s,"Это условная оценка для всей группы.",null,List.of()));
        }
        boolean cheaper=has(text,"дешев","эконом","сниз","сократ","cheaper","save");
        if(cheaper || has(text,"замен","replace","swap")) {
            var eligible=s.slots.values().stream().filter(slot->!s.removed.contains(slot.id())&&!s.protectedPoint(slot.id()))
                    .filter(slot->!cheaper || other(s,slot).costRub()<s.place(slot).costRub()).toList();
            var specific=eligible.stream().filter(slot->text.contains(normalize(s.place(slot).name()))).toList();
            if(!specific.isEmpty()) eligible=specific;
            var options=eligible.stream().limit(3).map(slot->new Suggestion(Action.REPLACE_POINT,slot.id(),null,null,
                    "Заменить «"+s.place(slot).name()+"» на «"+other(s,slot).name()+"»")).toList();
            return chatResult(options.isEmpty()?"Нет подходящих незакреплённых мест для замены.":"Выбери замену и подтверди её.",
                    render(s,"Маршрут пока не изменён.",null,options));
        }
        if(has(text,"что взять","вещ","packing","pack"))
            return chatResult("Для примера: документы, зарядное устройство, удобная обувь и одежда по сезону. "
                    +"Проверь реальный прогноз отдельно.",render(s,"Это подготовленный ответ, не персональная рекомендация.",null,List.of()));
        return chatResult("В деморежиме доступны создание одной из пяти поездок, замена мест, изменение бюджета, "
                +"перестроение при условном дожде и список вещей.",render(s,"Реальный ИИ не вызывался.",null,List.of()));
    }

    private static ChatResult chatResult(String message,View view) {return new ChatResult(true,NOTICE,message,view,cards());}
    private static Place other(Session s,Slot slot) {return s.replaced.contains(slot.id())?slot.main():slot.alternative();}
    private static String normalize(String s) {return s.toLowerCase(Locale.ROOT).replace('ё','е').strip();}
    private static boolean has(String text,String... words) {return Arrays.stream(words).anyMatch(text::contains);}
    private static boolean mentionsCity(String text,String id) {
        return switch(id) {
            case "spb" -> has(text,"петербург","питер","спб","petersburg");
            case "moscow" -> has(text,"москв","москов","moscow");
            case "kazan" -> has(text,"казан","kazan");
            case "sochi" -> has(text,"сочи","sochi");
            case "samara" -> has(text,"самар","samara");
            default -> false;
        };
    }
}
