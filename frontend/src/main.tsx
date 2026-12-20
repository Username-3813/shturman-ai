import { useState, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  Compass,
  ArrowRight,
  ArrowLeft,
  SlidersHorizontal,
  Sun,
  Moon,
  Sparkles,
  PlayCircle,
  X,
  CheckCircle,
  RotateCcw,
} from "lucide-react";
import "@fontsource-variable/manrope";
import "./style.css";

const trips = [
  ["Санкт-Петербург", "5 дней", "Эрмитаж", "Обед", "Исаакиевский собор"],
  ["Казань", "3 дня", "Казанский кремль", "Обед", "Улица Баумана"],
  ["Сочи", "7 дней", "Дендрарий", "Обед", "Морской вокзал"],
  ["Самара", "2 дня", "Площадь Куйбышева", "Обед", "Набережная Волги"],
  ["Москва", "3 дня", "Красная площадь", "Обед", "Парк Зарядье"],
];
function Demo({ trip }: { trip: string[] }) {
  const [done, setDone] = useState<number[]>([]);
  return (
    <>
      <small>Демо-режим · Пример первого дня</small>
      <h2>{trip[0]}</h2>
      {trip.slice(2).map((place, i) => (
        <button
          key={place}
          aria-pressed={done.includes(i)}
          className="row"
          onClick={() =>
            setDone(
              done.includes(i) ? done.filter((x) => x !== i) : [...done, i],
            )
          }
        >
          <b>{[10, 13, 15][i]}:00</b>
          {place}
          <CheckCircle />
        </button>
      ))}
      <button onClick={() => setDone([])}>
        <RotateCcw />
        Сбросить отметки
      </button>
    </>
  );
}
function App() {
  const [night, toggle] = useState(localStorage.theme === "dark");
  const [offset, move] = useState(0);
  const [query, edit] = useState("");
  const [settings, expand] = useState(false);
  const [panel, show] = useState("");
  const [city, choose] = useState(0);
  const modal = useRef<HTMLDialogElement>(null);
  const field = useRef<HTMLTextAreaElement>(null);
  function open(name: string) {
    show(name);
    modal.current?.showModal();
  }
  return (
    <main className={night ? "night" : ""}>
      <header>
        <a className="logo" href="#">
          <Compass size={34} />
          Штурман AI
        </a>
        <a href="#cities">Вдохновение</a>
        <button className="info" onClick={() => open("Как это работает")}>
          Как это работает
        </button>
        <button
          aria-label="Сменить тему"
          onClick={() => {
            localStorage.theme = night ? "light" : "dark";
            toggle(!night);
          }}
        >
          {night ? <Sun /> : <Moon />}
        </button>
        <button className="mint" onClick={() => open("Войти")}>
          Войти
        </button>
      </header>
      <section>
        <h1>Куда поедем?</h1>
        <p>Расскажи о поездке, и я составлю маршрут по дням</p>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (!query.trim()) {
              field.current?.focus();
              return;
            }
            open("План поездки");
          }}
        >
          <label>
            <Sparkles />
            <textarea
              ref={field}
              required
              maxLength={2000}
              aria-label="Описание поездки"
              value={query}
              onChange={(e) => edit(e.target.value)}
              placeholder="Хочу в Казань на 5 дней с семьёй. Любим историю и местную кухню."
            />
          </label>
          <div hidden={!settings} className="params">
            <label>
              Дней
              <input type="number" name="days" min="1" max="14" />
            </label>
            <label>
              Человек
              <input type="number" name="people" min="1" max="6" />
            </label>
            <label>
              Бюджет, ₽<input type="number" name="budget" min="0" />
            </label>
          </div>
          <footer>
            <button
              type="button"
              aria-expanded={settings}
              onClick={() => expand(!settings)}
            >
              <SlidersHorizontal />
              Параметры поездки
            </button>
            <button className="primary">
              Спланировать путешествие <ArrowRight />
            </button>
          </footer>
        </form>
        <button
          className="demo"
          onClick={() => {
            choose(0);
            open("demo");
          }}
        >
          <PlayCircle />
          Попробовать без регистрации
        </button>
      </section>
      <article id="cities">
        <footer>
          <h2>Популярные направления</h2>
          <button aria-label="Назад" onClick={() => move((offset + 4) % 5)}>
            <ArrowLeft />
          </button>
          <button aria-label="Вперёд" onClick={() => move((offset + 1) % 5)}>
            <ArrowRight />
          </button>
        </footer>
        <div className="grid">
          {[0, 1, 2, 3].map((n) => {
            const i = (offset + n) % 5;
            return (
              <button
                className="card"
                key={i}
                onClick={() => {
                  choose(i);
                  open("demo");
                }}
              >
                <img src={"./" + i + ".webp"} alt="" />
                <span>
                  {trips[i][0]}
                  <small>{trips[i][1]}</small>
                </span>
              </button>
            );
          })}
        </div>
      </article>
      <dialog
        aria-label={panel === "demo" ? "Демо-режим" : panel}
        ref={modal}
        onClose={() => show("")}
      >
        <button
          className="close"
          aria-label="Закрыть"
          onClick={() => modal.current?.close()}
        >
          <X />
        </button>
        {panel === "demo" ? (
          <Demo trip={trips[city]} />
        ) : (
          <>
            <h2>{panel}</h2>
            {panel === "Как это работает" ? (
              <p>
                Выбери город в разделе «Вдохновение». Нажми на место в
                расписании, чтобы отметить посещение. При закрытии примера
                отметки сбросятся.
              </p>
            ) : (
              <>
                <p>{panel === "План поездки" && query}</p>
                <p>
                  Это локальный прототип. Вход, регистрация и генерация маршрута
                  пока отключены. Данные формы остаются на странице.
                </p>
              </>
            )}
            <button
              className="primary"
              onClick={() => {
                choose(0);
                show("demo");
              }}
            >
              Открыть пример <ArrowRight />
            </button>
          </>
        )}
      </dialog>
    </main>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
